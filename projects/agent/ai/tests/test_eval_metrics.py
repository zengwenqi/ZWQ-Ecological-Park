"""评测指标纯函数测试（docs/04 §10.4）。"""

from __future__ import annotations

from agenthub_ai.eval.metrics import (
    aggregate_metrics,
    extract_citations,
    mean,
    recall_at_k,
    reciprocal_rank,
)
from agenthub_ai.eval.retriever import build_context, score_text, tokenize
from agenthub_ai.eval.retriever import RetrievedChunk


def test_recall_and_mrr_basic() -> None:
    retrieved = ["c1", "c2", "c3"]
    relevant = ["c2", "c3", "c9"]
    assert recall_at_k(retrieved, relevant) == 0.6667
    assert reciprocal_rank(retrieved, relevant) == 0.5


def test_recall_skips_no_answer_case() -> None:
    assert recall_at_k(["c1"], []) is None
    assert reciprocal_rank(["c1"], []) is None
    assert recall_at_k(["c1"], ["c2"]) == 0.0
    assert reciprocal_rank(["c1"], ["c2"]) == 0.0


def test_mean_ignores_none() -> None:
    assert mean([None, 0.5, 1.0]) == 0.75
    assert mean([]) is None


def test_extract_citations_filters_invalid_index() -> None:
    citations = extract_citations("结论[1]，补充[2]，越界[9]，重复[1]", ["c1", "c2"])
    assert citations == [{"index": 1, "chunkId": "c1"}, {"index": 2, "chunkId": "c2"}]


def test_aggregate_metrics() -> None:
    results = [
        {
            "recall": 1.0,
            "mrr": 1.0,
            "faithfulness": 1.0,
            "relevancy": 0.75,
            "contextPrecision": 0.5,
            "retrievedCount": 2,
            "answer": "答案[1]",
            "citations": [{"index": 1, "chunkId": "c1"}],
            "firstTokenMs": 100,
            "tokensIn": 10,
            "tokensOut": 5,
        },
        {
            "recall": 0.0,
            "mrr": 0.0,
            "faithfulness": None,
            "relevancy": None,
            "contextPrecision": None,
            "retrievedCount": 0,
            "answer": "",
            "citations": [],
            "firstTokenMs": 0,
            "tokensIn": 4,
            "tokensOut": 0,
        },
    ]
    metrics = aggregate_metrics(results, 0.000002)
    assert metrics["recall"] == 0.5
    assert metrics["mrr"] == 0.5
    assert metrics["faithfulness"] == 1.0
    assert metrics["relevancy"] == 0.75
    assert metrics["contextPrecision"] == 0.5
    assert metrics["emptyRate"] == 0.5
    assert metrics["citationCoverage"] == 1.0
    assert metrics["avgFirstTokenMs"] == 100.0
    assert metrics["totalCost"] == round(19 * 0.000002, 4)


def test_tokenize_and_score() -> None:
    tokens = tokenize("差旅住宿标准 ABC123")
    assert "差旅" in tokens
    assert "abc123" in tokens
    assert score_text(tokens, "员工差旅住宿标准为每晚 600 元") > 0
    assert score_text(tokens, "完全无关的内容") == 0


def test_build_context() -> None:
    chunk = RetrievedChunk(
        chunk_id="c1", doc_id="d1", kb_id="k1", content="内容", score=1.0, rank=1
    )
    assert build_context([chunk]) == "[1] 内容"
    assert build_context([]) == ""
