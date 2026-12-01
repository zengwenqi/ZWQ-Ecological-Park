"""评测检索器（docs/04 §10.3）。

P5 的向量检索链路尚未启用（Qdrant/embedding 关闭），本地评测降级为
基于 `chunk_meta` 的词面检索：中文按 bigram、英文按词元计算重合度，
结果确定、可复现，便于先跑通评测闭环。
"""

from __future__ import annotations

import logging
import re
import time
from dataclasses import dataclass
from typing import Sequence

from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase

logger = logging.getLogger(__name__)

_CJK_RE = re.compile(r"[\u4e00-\u9fff]+")
_LATIN_RE = re.compile(r"[a-z0-9_]+")
_MAX_CANDIDATES = 5000


@dataclass(slots=True, frozen=True)
class RetrievedChunk:
    chunk_id: str
    doc_id: str
    kb_id: str
    content: str
    score: float
    rank: int

    def to_dict(self) -> dict[str, object]:
        return {
            "chunkId": self.chunk_id,
            "docId": self.doc_id,
            "kbId": self.kb_id,
            "score": self.score,
            "rank": self.rank,
        }


def tokenize(text: str) -> set[str]:
    """中文 bigram + 英文词元；单字中文也保留，避免短问题零命中。"""

    lowered = (text or "").lower()
    tokens: set[str] = set()
    for segment in _CJK_RE.findall(lowered):
        if len(segment) == 1:
            tokens.add(segment)
            continue
        for index in range(len(segment) - 1):
            tokens.add(segment[index : index + 2])
    tokens.update(_LATIN_RE.findall(lowered))
    return tokens


def score_text(question_tokens: set[str], content: str) -> float:
    if not question_tokens:
        return 0.0
    content_tokens = tokenize(content)
    shared = question_tokens & content_tokens
    if not shared:
        return 0.0
    # 覆盖率为主，切片越长噪声越多，用平方根长度做轻微惩罚
    coverage = len(shared) / len(question_tokens)
    penalty = len(content_tokens) ** 0.5
    return round(coverage / penalty, 6) if penalty else 0.0


async def retrieve(
    question: str,
    kb_ids: Sequence[str],
    *,
    top_k: int,
    database: MySqlDatabase,
) -> list[RetrievedChunk]:
    """在启用的子块中做词面检索，按得分取前 top_k。"""

    started = time.perf_counter()
    sql = (
        "SELECT chunk_id, doc_id, kb_id, content FROM chunk_meta "
        "WHERE enabled = 1 AND level = 1"
    )
    params: list[object] = []
    cleaned_kb_ids = [item for item in kb_ids if item]
    if cleaned_kb_ids:
        placeholders = ", ".join(["%s"] * len(cleaned_kb_ids))
        sql += f" AND kb_id IN ({placeholders})"
        params.extend(cleaned_kb_ids)
    sql += " ORDER BY created_at DESC LIMIT %s"
    params.append(_MAX_CANDIDATES)

    try:
        rows = await database.query(sql, params)
    except DatabaseUnavailable:
        raise

    question_tokens = tokenize(question)
    scored: list[tuple[float, dict[str, object]]] = []
    for row in rows:
        score = score_text(question_tokens, str(row.get("content") or ""))
        if score > 0:
            scored.append((score, row))
    scored.sort(key=lambda item: (-item[0], len(str(item[1].get("content") or "")), str(item[1]["chunk_id"])))

    chunks: list[RetrievedChunk] = []
    for rank, (score, row) in enumerate(scored[: max(1, top_k)], start=1):
        chunks.append(
            RetrievedChunk(
                chunk_id=str(row["chunk_id"]),
                doc_id=str(row["doc_id"]),
                kb_id=str(row["kb_id"]),
                content=str(row.get("content") or ""),
                score=score,
                rank=rank,
            )
        )

    logger.info(
        "eval_retrieve",
        extra={
            "event": "eval_retrieve",
            "retrievedCount": len(chunks),
            "candidateCount": len(rows),
            "durationMs": int((time.perf_counter() - started) * 1000),
        },
    )
    return chunks


def build_context(chunks: Sequence[RetrievedChunk]) -> str:
    """按排名拼装带编号的上下文，供生成与 judge 使用。"""

    if not chunks:
        return ""
    blocks = [f"[{chunk.rank}] {chunk.content.strip()}" for chunk in chunks]
    return "\n".join(blocks)
