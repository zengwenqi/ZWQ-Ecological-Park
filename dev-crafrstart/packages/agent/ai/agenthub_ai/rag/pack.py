"""上下文装箱与引用编号（docs/04 §7.8、§7.9）。

父块按重排分降序装箱：同一父块只保留最高分子块，单文档最多 2 个父块、
最多 3 个文档，总预算 2800 token；超预算时跳过该父块继续尝试后续较小片段。
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence

from agenthub_ai.rag.retrieve.service import Hit
from agenthub_ai.rag.tables import table_view

CONTEXT_TOKEN_BUDGET = 2800
PARENT_TOKEN_MAX = 1200
DOC_PARENT_MAX = 2
DOC_MAX = 3
SNIPPET_MAX = 300


@dataclass(slots=True)
class Citation:
    index: int
    doc_id: str
    chunk_id: str
    parent_id: str
    title: str
    page: int | None
    score: float
    snippet: str
    heading_path: str

    def event_payload(self) -> dict[str, object]:
        """SSE `citation` 帧字段，与 docs/05 §11.8 对齐。"""

        return {
            "index": self.index,
            "docId": self.doc_id,
            "chunkId": self.chunk_id,
            "parentId": self.parent_id,
            "title": self.title,
            "page": self.page,
            "score": round(self.score, 3),
            "snippet": self.snippet[:SNIPPET_MAX],
            "headingPath": self.heading_path,
        }


@dataclass(slots=True)
class PackedContext:
    block: str
    citations: list[Citation]
    token_estimate: int
    skipped: int


def pack_context(
    hits: Sequence[Hit],
    *,
    budget_tokens: int = CONTEXT_TOKEN_BUDGET,
    parent_token_max: int = PARENT_TOKEN_MAX,
    doc_parent_max: int = DOC_PARENT_MAX,
    doc_max: int = DOC_MAX,
    table_enabled: bool = False,
    table_min_rows: int = 1,
    table_max_rows: int = 20,
    table_cell_max_chars: int = 60,
    table_max_chars: int = 1200,
) -> PackedContext:
    ordered = sorted(hits, key=lambda hit: (-hit.score, hit.chunk_id))
    seen_parents: set[str] = set()
    per_doc: dict[str, int] = {}
    blocks: list[str] = []
    citations: list[Citation] = []
    used = 0
    skipped = 0

    for hit in ordered:
        parent_key = hit.parent_id or hit.chunk_id
        if parent_key in seen_parents:
            continue
        doc_key = hit.doc_id or parent_key
        if doc_key not in per_doc and len(per_doc) >= doc_max:
            skipped += 1
            continue
        if per_doc.get(doc_key, 0) >= doc_parent_max:
            skipped += 1
            continue

        text = (hit.context or hit.snippet or "").strip()
        if not text:
            skipped += 1
            continue
        if table_enabled:
            view = table_view(
                text,
                min_rows=table_min_rows,
                max_rows=table_max_rows,
                cell_max_chars=table_cell_max_chars,
                max_chars=table_max_chars,
            )
            if view:
                text = f"{text}\n{view}"
        if len(text) > parent_token_max:
            text = text[:parent_token_max] + "…"
        cost = len(text)
        if used + cost > budget_tokens:
            skipped += 1
            continue

        index = len(citations) + 1
        blocks.append(f"[{index}] 来源：{_source(hit.title, hit.page)}\n内容：{text}")
        citations.append(
            Citation(
                index=index,
                doc_id=hit.doc_id,
                chunk_id=hit.chunk_id,
                parent_id=parent_key,
                title=hit.title,
                page=hit.page,
                score=hit.score,
                snippet=hit.snippet,
                heading_path=hit.heading_path,
            )
        )
        seen_parents.add(parent_key)
        per_doc[doc_key] = per_doc.get(doc_key, 0) + 1
        used += cost

    block = "<context>\n" + "\n\n".join(blocks) + "\n</context>" if blocks else ""
    return PackedContext(block=block, citations=citations, token_estimate=used, skipped=skipped)


def _source(title: str, page: int | None) -> str:
    name = title or "知识库片段"
    return f"《{name}》 第 {page} 页" if isinstance(page, int) else f"《{name}》"
