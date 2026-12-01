"""M7 离线检索实验工具（docs/03 §12 E2/E3/E5）。

实验在内存中完成，不写业务库、不占用 Qdrant 集合：
- 分块：固定窗口与父子分块两种策略，保留原文偏移用于计算上下文完整度；
- 召回：复用生产侧嵌入模型、BM25 分词、RRF 融合与重排客户端；
- 指标：Recall@K、MRR、Precision@K、命中率（Span Hit@K）、上下文完整度。
"""

from __future__ import annotations

import math
import time
from dataclasses import dataclass
from typing import Any, Sequence

import bm25s
import numpy as np

from agenthub_ai.eval.metrics import mean, recall_at_k, reciprocal_rank
from agenthub_ai.rag.bm25_index import tokenize
from agenthub_ai.rag.embedding import SiliconFlowClient
from agenthub_ai.rag.retrieve.service import Hit, fuse


@dataclass(slots=True, frozen=True)
class Chunk:
    """带原文偏移的检索单元；父子分块时额外记录父块。"""

    chunk_id: str
    doc_id: str
    text: str
    start: int
    end: int
    parent_id: str = ""
    parent_text: str = ""
    parent_start: int = 0
    parent_end: int = 0


@dataclass(slots=True, frozen=True)
class QueryCase:
    """一条评测查询；gold 为语料中的原文片段，允许多段。"""

    query: str
    gold: tuple[str, ...]


@dataclass(slots=True, frozen=True)
class ResolvedCase:
    query: str
    spans: tuple[tuple[int, int], ...]


def split_fixed(
    text: str,
    *,
    doc_id: str = "doc",
    target: int = 500,
    overlap: int = 50,
) -> list[Chunk]:
    """固定窗口分块；步长 = target - overlap，偏移与原文严格对齐。"""

    size = max(1, target)
    step = max(size - max(0, min(overlap, size // 2)), 1)
    chunks: list[Chunk] = []
    index = 0
    for offset in range(0, len(text), step):
        end = min(offset + size, len(text))
        piece = text[offset:end]
        if piece.strip():
            chunks.append(Chunk(f"{doc_id}-f{index}", doc_id, piece, offset, end))
            index += 1
        if end >= len(text):
            break
    return chunks


def split_parent_child(
    text: str,
    *,
    doc_id: str = "doc",
    parent_target: int = 1200,
    child_target: int = 300,
    child_overlap: int = 50,
) -> list[Chunk]:
    """按段落聚合父块，再在父块内切子块；语义对齐 Java ChunkSplitter。"""

    children: list[Chunk] = []
    index = 0
    step = max(child_target - max(0, min(child_overlap, child_target // 2)), 1)
    for parent_index, (parent_start, parent_end) in enumerate(_parent_spans(text, parent_target)):
        parent_text = text[parent_start:parent_end]
        parent_id = f"{doc_id}-p{parent_index}"
        for offset in range(0, len(parent_text), step):
            child_end = min(offset + child_target, len(parent_text))
            piece = parent_text[offset:child_end]
            if piece.strip():
                children.append(
                    Chunk(
                        chunk_id=f"{doc_id}-c{index}",
                        doc_id=doc_id,
                        text=piece,
                        start=parent_start + offset,
                        end=parent_start + child_end,
                        parent_id=parent_id,
                        parent_text=parent_text,
                        parent_start=parent_start,
                        parent_end=parent_end,
                    )
                )
                index += 1
            if child_end >= len(parent_text):
                break
    return children


def resolve_spans(text: str, snippets: Sequence[str]) -> tuple[tuple[int, int], ...]:
    """把原文片段定位为字符区间；找不到时直接失败，避免实验静默失真。"""

    spans: list[tuple[int, int]] = []
    for snippet in snippets:
        start = text.find(snippet)
        if start < 0:
            raise ValueError(f"语料中不存在标注片段: {snippet[:40]}")
        spans.append((start, start + len(snippet)))
    return tuple(spans)


def relevant_ids(chunks: Sequence[Chunk], spans: Sequence[tuple[int, int]]) -> list[str]:
    """与任一标注区间有交集的切片即视为相关。"""

    return [
        chunk.chunk_id
        for chunk in chunks
        if any(chunk.start < end and chunk.end > start for start, end in spans)
    ]


def span_hit_at_k(
    chunks_by_id: dict[str, Chunk],
    retrieved: Sequence[str],
    spans: Sequence[tuple[int, int]],
    *,
    use_parent: bool = False,
) -> float:
    """标注片段被任一命中切片覆盖的比例。"""

    if not spans:
        return 0.0
    ranges = [_context_range(chunks_by_id.get(item), use_parent) for item in retrieved]
    hits = [
        1.0
        if any(item is not None and item[0] < end and item[1] > start for item in ranges)
        else 0.0
        for start, end in spans
    ]
    return round(sum(hits) / len(hits), 4)


def context_completeness(
    chunks_by_id: dict[str, Chunk],
    retrieved: Sequence[str],
    spans: Sequence[tuple[int, int]],
    *,
    use_parent: bool = False,
) -> float:
    """召回上下文对标注片段的字符覆盖率，用于衡量答案完整性。"""

    if not spans:
        return 0.0
    ranges = [
        item
        for item in (_context_range(chunks_by_id.get(chunk_id), use_parent) for chunk_id in retrieved)
        if item is not None
    ]
    covered = 0
    total = 0
    for start, end in spans:
        total += end - start
        covered += _covered_length(ranges, start, end)
    return round(covered / total, 4) if total else 0.0


def precision_at_k(retrieved: Sequence[str], relevant: Sequence[str]) -> float:
    if not retrieved:
        return 0.0
    relevant_set = set(relevant)
    return round(sum(1 for item in retrieved if item in relevant_set) / len(retrieved), 4)


async def run_config(
    name: str,
    *,
    chunks: Sequence[Chunk],
    cases: Sequence[ResolvedCase],
    embedder: SiliconFlowClient,
    mode: str,
    rerank: bool,
    dense_top_k: int = 20,
    sparse_top_k: int = 20,
    rerank_candidates: int = 20,
    top_k: int = 5,
    rrf_k: int = 60,
) -> dict[str, Any]:
    """执行一组检索配置并返回逐查询明细与聚合指标。

    mode 取 dense / sparse / hybrid；rerank=True 时对候选 TopN（由 rerank_candidates 控制）调用重排模型。
    """

    if mode not in ("dense", "sparse", "hybrid"):
        raise ValueError(f"未知检索模式: {mode}")

    vectors = np.asarray(await embedder.embed([chunk.text for chunk in chunks]), dtype=np.float32)
    query_vectors = np.asarray(await embedder.embed([case.query for case in cases]), dtype=np.float32)
    sparse_index = _SparseIndex(chunks)
    by_id = {chunk.chunk_id: chunk for chunk in chunks}

    rows: list[dict[str, Any]] = []
    for case, vector in zip(cases, query_vectors, strict=True):
        dense = _dense_hits(chunks, vectors, vector, dense_top_k)
        sparse = sparse_index.search(case.query, sparse_top_k)
        rerank_ms = 0.0
        if mode == "dense":
            candidates = dense
        elif mode == "sparse":
            candidates = sparse
        else:
            candidates = fuse(dense, sparse, rrf_k=rrf_k)
        if rerank:
            ordered, rerank_ms = await _rerank(
                case.query,
                candidates[: min(dense_top_k, rerank_candidates)],
                by_id,
                embedder,
            )
            ordered = ordered[:top_k]
        else:
            ordered = candidates[:top_k]

        retrieved = [hit.chunk_id for hit in ordered]
        relevant = relevant_ids(chunks, case.spans)
        completeness = context_completeness(by_id, retrieved, case.spans)
        rows.append(
            {
                "query": case.query,
                "retrieved": retrieved,
                "relevant": relevant,
                "recall": recall_at_k(retrieved, relevant),
                "mrr": reciprocal_rank(retrieved, relevant),
                "precision": precision_at_k(retrieved, relevant),
                "spanHit": span_hit_at_k(by_id, retrieved, case.spans),
                "completeness": completeness,
                "fullContainment": 1.0 if completeness >= 1.0 else 0.0,
                "rerankMs": round(rerank_ms, 1),
            }
        )

    return {
        "name": name,
        "mode": mode,
        "rerank": rerank,
        "topK": top_k,
        "summary": _summarize(rows),
        "queries": rows,
    }


def _parent_summary(
    result: dict[str, Any],
    chunks: Sequence[Chunk],
    spans_by_query: dict[str, Sequence[tuple[int, int]]],
) -> dict[str, Any]:
    by_id = {chunk.chunk_id: chunk for chunk in chunks}
    rows: list[dict[str, Any]] = []
    for row in result["queries"]:
        spans = spans_by_query[row["query"]]
        completeness = context_completeness(by_id, row["retrieved"], spans, use_parent=True)
        rows.append(
            {
                **row,
                "completeness": completeness,
                "fullContainment": 1.0 if completeness >= 1.0 else 0.0,
            }
        )
    return {
        **result,
        "name": f"{result['name']}_expanded",
        "summary": _summarize(rows),
        "queries": rows,
    }


def parent_variant(
    result: dict[str, Any],
    chunks: Sequence[Chunk],
    cases: Sequence[ResolvedCase],
) -> dict[str, Any]:
    """把子块命中回溯到父块后重新计算完整度，用于 E5 对照。"""

    spans_by_query = {case.query: case.spans for case in cases}
    return _parent_summary(result, chunks, spans_by_query)


async def _rerank(
    query: str,
    fused: Sequence[Hit],
    by_id: dict[str, Chunk],
    embedder: SiliconFlowClient,
) -> tuple[list[Hit], float]:
    documents = [by_id[hit.chunk_id].text if hit.chunk_id in by_id else hit.snippet for hit in fused]
    if not documents:
        return [], 0.0
    started = time.perf_counter()
    ranked = await embedder.rerank(query, documents, len(documents))
    elapsed = (time.perf_counter() - started) * 1000
    ordered: list[Hit] = []
    for index, score in ranked:
        if 0 <= index < len(fused):
            hit = fused[index]
            ordered.append(Hit(hit.chunk_id, hit.doc_id, float(score), snippet=hit.snippet))
    return ordered, elapsed


def _dense_hits(
    chunks: Sequence[Chunk],
    vectors: np.ndarray,
    query_vector: np.ndarray,
    top_k: int,
) -> list[Hit]:
    scores = vectors @ query_vector
    order = sorted(range(len(chunks)), key=lambda index: (-float(scores[index]), chunks[index].chunk_id))
    return [
        Hit(chunks[index].chunk_id, chunks[index].doc_id, float(scores[index]))
        for index in order[: max(1, top_k)]
    ]


class _SparseIndex:
    """进程内 bm25s 索引，分词与生产侧 bm25_index.tokenize 保持一致。"""

    def __init__(self, chunks: Sequence[Chunk]) -> None:
        self._chunks = list(chunks)
        self._retriever = bm25s.BM25()
        self._retriever.index([tokenize(chunk.text) for chunk in self._chunks])

    def search(self, query: str, top_k: int) -> list[Hit]:
        tokens = tokenize(query)
        if not tokens or not self._chunks:
            return []
        results, scores = self._retriever.retrieve(
            [tokens], k=min(max(1, top_k), len(self._chunks))
        )
        hits: list[Hit] = []
        for position, score in zip(results[0], scores[0], strict=False):
            index = int(position)
            value = float(score)
            if 0 <= index < len(self._chunks) and value > 0:
                chunk = self._chunks[index]
                hits.append(Hit(chunk.chunk_id, chunk.doc_id, value))
        hits.sort(key=lambda hit: (-hit.score, hit.chunk_id))
        return hits


def _summarize(rows: Sequence[dict[str, Any]]) -> dict[str, Any]:
    return {
        "queries": len(rows),
        "recall@5": mean(row.get("recall") for row in rows),
        "mrr": mean(row.get("mrr") for row in rows),
        "precision@5": mean(row.get("precision") for row in rows),
        "spanHit@5": mean(row.get("spanHit") for row in rows),
        "contextCompleteness": mean(row.get("completeness") for row in rows),
        "fullContainment": mean(row.get("fullContainment") for row in rows),
        "avgRerankMs": mean(row.get("rerankMs") for row in rows),
        "p95RerankMs": _percentile([row.get("rerankMs") for row in rows], 0.95),
    }


def _percentile(values: Sequence[float | None], ratio: float) -> float | None:
    """最近秩法百分位，用于复核重排 P95 是否满足 250ms 预算（docs/03 §12.4）。"""

    cleaned = sorted(float(value) for value in values if value is not None)
    if not cleaned:
        return None
    index = max(0, math.ceil(ratio * len(cleaned)) - 1)
    return round(cleaned[min(index, len(cleaned) - 1)], 1)


def _context_range(chunk: Chunk | None, use_parent: bool) -> tuple[int, int] | None:
    if chunk is None:
        return None
    if use_parent and chunk.parent_id:
        return chunk.parent_start, chunk.parent_end
    return chunk.start, chunk.end


def _covered_length(
    ranges: Sequence[tuple[int, int]],
    start: int,
    end: int,
) -> int:
    clipped = sorted(
        (max(item_start, start), min(item_end, end))
        for item_start, item_end in ranges
        if item_start < end and item_end > start
    )
    covered = 0
    cursor = start
    for item_start, item_end in clipped:
        item_start = max(item_start, cursor)
        if item_end > item_start:
            covered += item_end - item_start
            cursor = item_end
    return covered


def _parent_spans(text: str, target: int) -> list[tuple[int, int]]:
    """按段落聚合父块字符区间，避免把一句话切在两个父块之间。"""

    spans: list[tuple[int, int]] = []
    current: tuple[int, int] | None = None
    cursor = 0
    for raw in text.split("\n"):
        line_start = cursor
        cursor += len(raw) + 1
        stripped = raw.strip()
        if not stripped:
            continue
        lead = len(raw) - len(raw.lstrip())
        content_start = line_start + lead
        content_end = line_start + len(raw.rstrip())
        if current is None:
            current = (content_start, content_end)
            continue
        if (current[1] - current[0]) + 1 + (content_end - content_start) > target:
            spans.append(current)
            current = (content_start, content_end)
        else:
            current = (current[0], content_end)
    if current is not None:
        spans.append(current)
    return spans


def stdev(values: Sequence[float | None]) -> float | None:
    cleaned = [float(value) for value in values if value is not None]
    if len(cleaned) < 2:
        return None
    average = sum(cleaned) / len(cleaned)
    variance = sum((value - average) ** 2 for value in cleaned) / len(cleaned)
    return round(math.sqrt(variance), 4)
