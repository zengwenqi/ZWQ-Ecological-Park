"""多向量 / ColBERT 式晚期交互近似（docs/04 §7.19）。

本工程的嵌入服务只提供切片级单向量，无法取得 token 级向量，因此不做真 ColBERT，
而是做「晚期交互近似」：查询侧把改写问题、子查询与同义扩展文本分别嵌入组成
多向量集合；文档侧把同一父块下的多个子切片向量组成集合；打分使用 MaxSim，
先对查询维取最大、再对父块内子切片取最大，最后作为独立召回路参与 RRF。
"""

from __future__ import annotations

import logging
import math
from dataclasses import dataclass
from typing import Any, Sequence

logger = logging.getLogger(__name__)

# 单条查询文本截断长度，避免异常长的扩展串拖慢嵌入接口
TEXT_MAX_CHARS = 200


@dataclass(slots=True, frozen=True)
class DocVector:
    """文档侧向量：按父块归组的子切片向量。"""

    chunk_id: str
    doc_id: str
    parent_id: str
    vector: list[float]


@dataclass(slots=True, frozen=True)
class MultiVectorHit:
    """父块级 MaxSim 命中，`chunk_id` 取父块内得分最高的子切片。"""

    chunk_id: str
    doc_id: str
    score: float
    query_index: int
    child_count: int


def build_query_texts(
    rewritten: str,
    sub_queries: Sequence[str],
    expansion_text: str = "",
    *,
    max_queries: int = 4,
) -> list[str]:
    """按「改写问题 → 子查询 → 同义扩展文本」顺序去重，最多保留 `max_queries` 条。"""

    texts: list[str] = []
    seen: set[str] = set()
    for raw in [rewritten, *sub_queries, expansion_text]:
        text = " ".join(str(raw or "").split())[:TEXT_MAX_CHARS]
        key = text.casefold()
        if not text or key in seen:
            continue
        seen.add(key)
        texts.append(text)
        if len(texts) >= max(1, max_queries):
            break
    return texts


def collect_documents(rows: Sequence[dict[str, Any]]) -> list[DocVector]:
    """把 Qdrant `with_vector` 检索结果转成文档向量；缺向量或缺 chunkId 的行直接跳过。"""

    documents: list[DocVector] = []
    for row in rows:
        payload = row.get("payload") or {}
        chunk_id = str(payload.get("chunk_id") or "")
        vector = row.get("vector")
        if not chunk_id or not isinstance(vector, list) or not vector:
            continue
        documents.append(
            DocVector(
                chunk_id=chunk_id,
                doc_id=str(payload.get("doc_id") or ""),
                parent_id=str(payload.get("parent_id") or chunk_id),
                vector=[float(value) for value in vector],
            )
        )
    return documents


def cosine(left: Sequence[float], right: Sequence[float]) -> float:
    """余弦相似度；维度不一致或零向量返回 0，避免异常中断召回。"""

    if not left or not right or len(left) != len(right):
        return 0.0
    dot = sum(float(a) * float(b) for a, b in zip(left, right))
    left_norm = math.sqrt(sum(float(value) * float(value) for value in left))
    right_norm = math.sqrt(sum(float(value) * float(value) for value in right))
    if left_norm == 0 or right_norm == 0:
        return 0.0
    return dot / (left_norm * right_norm)


def maxsim_documents(
    query_vectors: Sequence[Sequence[float]],
    documents: Sequence[DocVector],
    *,
    min_score: float = 0.0,
    limit: int = 20,
) -> tuple[list[MultiVectorHit], int]:
    """父块级 MaxSim，返回命中列表与参与聚合的父块数。

    父块内所有子切片向量组成文档向量集合；先对每个子切片取查询维最大值，
    再在父块内取最大，得到该父块的相似度，并以其最佳子切片作为命中切片。
    """

    if not query_vectors or not documents:
        return [], 0
    groups: dict[str, list[DocVector]] = {}
    for document in documents:
        groups.setdefault(document.parent_id, []).append(document)

    hits: list[MultiVectorHit] = []
    for children in groups.values():
        best: MultiVectorHit | None = None
        for document in children:
            for index, vector in enumerate(query_vectors):
                score = cosine(vector, document.vector)
                if best is None or score > best.score:
                    best = MultiVectorHit(
                        chunk_id=document.chunk_id,
                        doc_id=document.doc_id,
                        score=round(score, 6),
                        query_index=index,
                        child_count=len(children),
                    )
        if best is not None and best.score >= min_score:
            hits.append(best)

    ordered = sorted(hits, key=lambda item: (-item.score, item.chunk_id))[: max(1, limit)]
    return ordered, len(groups)
