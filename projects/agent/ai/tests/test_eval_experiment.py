"""M7 检索实验工具单测（docs/03 §12）。"""

from __future__ import annotations

from agenthub_ai.eval.experiment import (
    Chunk,
    QueryCase,
    ResolvedCase,
    context_completeness,
    parent_variant,
    precision_at_k,
    relevant_ids,
    resolve_spans,
    span_hit_at_k,
    split_fixed,
    split_parent_child,
    stdev,
)

TEXT = (
    "# 标题\n\n"
    "第一段介绍系统目标与约束。\n"
    "第二段说明检索链路与重排策略。\n\n"
    "第三段给出评测指标与实验设计。\n"
)


def test_split_fixed_offsets_align_with_source() -> None:
    chunks = split_fixed(TEXT, doc_id="d", target=20, overlap=5)
    assert chunks
    for chunk in chunks:
        assert TEXT[chunk.start : chunk.end] == chunk.text
    assert chunks[0].start == 0
    assert chunks[-1].end == len(TEXT)
    assert all(chunks[index].start < chunks[index + 1].start for index in range(len(chunks) - 1))


def test_split_parent_child_keeps_parent_linkage() -> None:
    chunks = split_parent_child(TEXT, doc_id="d", parent_target=30, child_target=12, child_overlap=3)
    assert chunks
    for chunk in chunks:
        assert TEXT[chunk.start : chunk.end] == chunk.text
        assert chunk.parent_start <= chunk.start < chunk.end <= chunk.parent_end
        assert TEXT[chunk.parent_start : chunk.parent_end] == chunk.parent_text
        assert chunk.parent_id.startswith("d-p")
    assert len({chunk.parent_id for chunk in chunks}) >= 2


def test_resolve_spans_and_relevance() -> None:
    spans = resolve_spans(TEXT, ("第二段说明检索链路与重排策略。",))
    chunks = [
        Chunk("c1", "d", "第一段", 0, 10),
        Chunk("c2", "d", "第二段", 12, 40),
        Chunk("c3", "d", "第三段", 41, 60),
    ]
    assert relevant_ids(chunks, spans) == ["c2"]


def test_span_hit_and_parent_completeness() -> None:
    chunks = [
        Chunk("c1", "d", "前半", 0, 10, parent_id="p1", parent_text="父块一", parent_start=0, parent_end=20),
        Chunk("c2", "d", "后半", 10, 20, parent_id="p1", parent_text="父块一", parent_start=0, parent_end=20),
        Chunk("c3", "d", "其他", 20, 30, parent_id="p2", parent_text="父块二", parent_start=20, parent_end=30),
    ]
    by_id = {chunk.chunk_id: chunk for chunk in chunks}
    spans = ((3, 17),)
    assert span_hit_at_k(by_id, ["c1"], spans) == 1.0
    assert context_completeness(by_id, ["c1"], spans) == 0.5
    assert context_completeness(by_id, ["c1"], spans, use_parent=True) == 1.0
    assert span_hit_at_k(by_id, ["c3"], spans) == 0.0


def test_parent_variant_recomputes_completeness() -> None:
    chunks = [
        Chunk("c1", "d", "前半", 0, 10, parent_id="p1", parent_text="父块一", parent_start=0, parent_end=20),
        Chunk("c2", "d", "其他", 20, 30, parent_id="p2", parent_text="父块二", parent_start=20, parent_end=30),
    ]
    cases = [ResolvedCase("q", ((3, 17),))]
    base = {
        "name": "E5",
        "mode": "hybrid",
        "rerank": True,
        "topK": 5,
        "queries": [
            {
                "query": "q",
                "retrieved": ["c1"],
                "completeness": 0.5,
                "fullContainment": 0.0,
                "recall": 1.0,
                "mrr": 1.0,
                "precision": 1.0,
                "spanHit": 1.0,
                "rerankMs": 100.0,
            }
        ],
    }
    expanded = parent_variant(base, chunks, cases)
    assert expanded["name"] == "E5_expanded"
    assert expanded["queries"][0]["completeness"] == 1.0
    assert expanded["summary"]["contextCompleteness"] == 1.0


def test_precision_and_stdev() -> None:
    assert precision_at_k(["a", "b", "c"], ["b", "d"]) == 0.3333
    assert precision_at_k([], ["b"]) == 0.0
    assert stdev([1.0, 1.0]) == 0.0
    assert stdev([1.0]) is None


def test_query_case_defaults() -> None:
    case = QueryCase("问题", ("答案",))
    assert case.gold == ("答案",)
