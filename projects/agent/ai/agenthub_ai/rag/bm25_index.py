"""BM25 分片索引（docs/04 §6.8、docs/05 §8.3）。

每个文档一个分片，目录 ``{root}/{kb_id}/{version}/{doc_id}/``，写入采用
临时目录 + 原子替换；查询时加载同版本全部分片并按分数归并取 TopK。
"""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import shutil
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Sequence

import bm25s
import jieba

logger = logging.getLogger(__name__)

_PUNCT_RE = re.compile(r"^[\W_]+$", re.UNICODE)
MANIFEST = "manifest.json"
TOKENS = "tokens.json"
_CACHE_LIMIT = 16


@dataclass(slots=True, frozen=True)
class Bm25Hit:
    chunk_id: str
    doc_id: str
    score: float


def tokenize(text: str) -> list[str]:
    """jieba 精确模式 + 小写化，过滤纯标点与空白。"""

    tokens: list[str] = []
    for raw in jieba.cut((text or "").lower()):
        token = raw.strip()
        if token and not _PUNCT_RE.match(token):
            tokens.append(token)
    return tokens


class Bm25Store:
    def __init__(self, root: str | Path) -> None:
        self._root = Path(root)
        self._cache: dict[str, tuple[float, bm25s.BM25, list[dict[str, Any]]]] = {}

    def version_dir(self, kb_id: str, index_version: int) -> Path:
        return self._root / kb_id / str(index_version)

    def shard_dir(self, kb_id: str, index_version: int, doc_id: str) -> Path:
        return self.version_dir(kb_id, index_version) / doc_id

    def build_shard(
        self,
        kb_id: str,
        index_version: int,
        doc_id: str,
        chunks: Sequence[dict[str, Any]],
    ) -> int:
        """写入单文档分片；chunks 需含 chunk_id、doc_id、content。"""

        if not chunks:
            return 0
        version_dir = self.version_dir(kb_id, index_version)
        version_dir.mkdir(parents=True, exist_ok=True)
        target = self.shard_dir(kb_id, index_version, doc_id)
        temp = version_dir / f".tmp-{doc_id}-{uuid.uuid4().hex[:8]}"
        temp.mkdir(parents=True, exist_ok=True)
        try:
            tokens = [tokenize(str(chunk.get("content") or "")) for chunk in chunks]
            retriever = bm25s.BM25()
            retriever.index(tokens)
            retriever.save(str(temp))
            payload = [
                {
                    "chunkId": str(chunk["chunk_id"]),
                    "docId": str(chunk.get("doc_id") or doc_id),
                    "content": str(chunk.get("content") or ""),
                }
                for chunk in chunks
            ]
            (temp / TOKENS).write_text(
                json.dumps(payload, ensure_ascii=False), encoding="utf-8"
            )
            if target.exists():
                shutil.rmtree(target)
            os.replace(temp, target)
        finally:
            if temp.exists():
                shutil.rmtree(temp, ignore_errors=True)
        self._update_manifest(kb_id, index_version, doc_id, len(chunks))
        self._cache.pop(str(target), None)
        logger.info(
            "bm25_shard_built",
            extra={
                "event": "bm25_shard",
                "kbId": kb_id,
                "indexVersion": index_version,
                "docId": doc_id,
                "chunkCount": len(chunks),
            },
        )
        return len(chunks)

    def active_version(self, kb_id: str) -> int | None:
        root = self._root / kb_id
        if not root.exists():
            return None
        versions = [
            int(child.name)
            for child in root.iterdir()
            if child.is_dir() and child.name.isdigit()
        ]
        return max(versions) if versions else None

    def has_shards(self, kb_id: str, index_version: int) -> bool:
        version_dir = self.version_dir(kb_id, index_version)
        return version_dir.exists() and any(
            child.is_dir() and not child.name.startswith(".") for child in version_dir.iterdir()
        )

    def search(self, kb_id: str, query: str, top_k: int) -> list[Bm25Hit]:
        version = self.active_version(kb_id)
        if version is None:
            return []
        query_tokens = tokenize(query)
        if not query_tokens:
            return []
        version_dir = self.version_dir(kb_id, version)
        merged: dict[str, float] = {}
        for shard in sorted(version_dir.iterdir()):
            if not shard.is_dir() or shard.name.startswith("."):
                continue
            retriever, payload = self._load(shard)
            if retriever is None or not payload:
                continue
            try:
                results, scores = retriever.retrieve([query_tokens], k=min(top_k, len(payload)))
            except (ValueError, IndexError, KeyError):
                logger.warning(
                    "bm25_shard_query_failed",
                    extra={"event": "bm25_query_failed", "shard": str(shard)},
                )
                continue
            for position, score in zip(results[0], scores[0], strict=False):
                index = int(position)
                if index < 0 or index >= len(payload):
                    continue
                value = float(score)
                if value <= 0:
                    continue
                chunk = payload[index]
                chunk_id = str(chunk["chunkId"])
                if value > merged.get(chunk_id, 0.0):
                    merged[chunk_id] = value
        ranked = sorted(merged.items(), key=lambda item: (-item[1], item[0]))[: max(1, top_k)]
        by_chunk = self._chunk_docs(kb_id, version)
        return [
            Bm25Hit(chunk_id=chunk_id, doc_id=by_chunk.get(chunk_id, ""), score=round(score, 6))
            for chunk_id, score in ranked
        ]

    def _load(self, shard: Path) -> tuple[bm25s.BM25 | None, list[dict[str, Any]]]:
        key = str(shard)
        tokens_file = shard / TOKENS
        try:
            stamp = tokens_file.stat().st_mtime
        except OSError:
            return None, []
        cached = self._cache.get(key)
        if cached and cached[0] == stamp:
            return cached[1], cached[2]
        try:
            retriever = bm25s.BM25.load(str(shard))
            payload = json.loads(tokens_file.read_text(encoding="utf-8"))
        except (OSError, ValueError, KeyError):
            logger.warning("bm25_shard_load_failed", extra={"event": "bm25_load_failed", "shard": key})
            return None, []
        if len(self._cache) >= _CACHE_LIMIT:
            self._cache.pop(next(iter(self._cache)))
        self._cache[key] = (stamp, retriever, payload)
        return retriever, payload

    def _chunk_docs(self, kb_id: str, index_version: int) -> dict[str, str]:
        version_dir = self.version_dir(kb_id, index_version)
        mapping: dict[str, str] = {}
        for shard in version_dir.iterdir():
            if not shard.is_dir() or shard.name.startswith("."):
                continue
            tokens_file = shard / TOKENS
            if not tokens_file.exists():
                continue
            try:
                payload = json.loads(tokens_file.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue
            for chunk in payload:
                mapping[str(chunk["chunkId"])] = str(chunk.get("docId") or shard.name)
        return mapping

    def _update_manifest(self, kb_id: str, index_version: int, doc_id: str, chunk_count: int) -> None:
        version_dir = self.version_dir(kb_id, index_version)
        manifest_file = version_dir / MANIFEST
        manifest: dict[str, Any] = {
            "v": 1,
            "kbId": kb_id,
            "indexVersion": index_version,
            "builtAt": int(time.time() * 1000),
            "shards": [],
        }
        if manifest_file.exists():
            try:
                existing = json.loads(manifest_file.read_text(encoding="utf-8"))
                if isinstance(existing, dict):
                    manifest.update({key: existing[key] for key in ("v", "builtAt") if key in existing})
                    manifest["shards"] = [
                        item for item in existing.get("shards", []) if item.get("docId") != doc_id
                    ]
            except (OSError, ValueError):
                pass
        checksum = hashlib.sha256(f"{doc_id}:{chunk_count}".encode("utf-8")).hexdigest()
        manifest["shards"].append(
            {"docId": doc_id, "chunkCount": chunk_count, "checksum": f"sha256:{checksum}"}
        )
        manifest_file.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
