"""多路召回融合优化：自适应权重、贡献明细与近重复/配额抑制（docs/04 §7.15）。"""

from __future__ import annotations

import pytest

from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.retrieve.service import (
    Hit,
    RetrievalOptions,
    adaptive_weights,
    fuse_routes,
    retrieve,
    suppress_fused,
)


def _content(chunk_id: str, doc_id: str, text: str, parent_id: str = "") -> dict:
    return {
        "chunk_id": chunk_id,
        "doc_id": doc_id,
        "content": text,
        "page_start": 1,
        "parent_id": parent_id or None,
        "level": 1,
        "heading_path": "",
    }


class FakeDatabase:
    def __init__(self, contents: dict[str, dict]) -> None:
        self.contents = contents

    async def query(self, sql: str, params=()):
        if "FROM chunk_meta" in sql:
            if "level = 0" in sql:
                return []
            return [self.contents[item] for item in params if item in self.contents]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        return []


class FakeEmbedder:
    ready = True
    rerank_ready = True

    async def embed(self, texts):
        return [[1.0, 0.0, 0.0] for _ in texts]

    async def rerank(self, query, documents, top_n):
        return [(index, round(0.9 - index * 0.1, 2)) for index in range(len(documents))]


class StaticQdrant:
    enabled = True

    def __init__(self, rows: list[tuple[str, str]]) -> None:
        self.rows = rows

    async def search(self, name, vector, *, kb_id, limit):
        return [
            {"id": f"p{chunk_id}", "score": 1.0 - index * 0.05,
             "payload": {"chunk_id": chunk_id, "doc_id": doc_id}}
            for index, (chunk_id, doc_id) in enumerate(self.rows[:limit])
        ]


class StaticBm25:
    def __init__(self, rows: list[tuple[str, str, float]] | None = None) -> None:
        self.rows = rows or []

    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        return [Bm25Hit(chunk_id, doc_id, score) for chunk_id, doc_id, score in self.rows[:top_k]]


def _options(**overrides) -> RetrievalOptions:
    base = {
        "decompose_enabled": False,
        "graph_enabled": False,
        "fusion_adaptive_enabled": True,
        "fusion_dedupe_enabled": True,
        "fusion_doc_quota": 3,
        "fusion_simhash_distance": 3,
        "candidate_pool": 10,
        "rerank_candidates": 5,
        "rerank_min_score": 0.0,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


def test_adaptive_weights_boosts_sparse_for_structured_queries():
    dense, sparse, info = adaptive_weights("SLA 99.9% 的要求", 1.0, 1.0)

    assert info["features"] == ["digits", "latin"]
    assert dense == pytest.approx(1.0)
    assert sparse == pytest.approx(1.4)


def test_adaptive_weights_boosts_dense_for_long_semantic_question():
    dense, sparse, info = adaptive_weights("公司对于员工长期出差的住宿费用报销标准是怎样规定的呢", 1.0, 1.0)

    assert info["features"] == []
    assert dense == pytest.approx(1.3)
    assert sparse == pytest.approx(1.0)


def test_adaptive_weights_keeps_plain_short_query_and_zero_weight():
    dense, sparse, info = adaptive_weights("住宿标准", 1.0, 1.0)
    assert (dense, sparse) == (1.0, 1.0)
    assert info["features"] == []

    # 显式配零的通道仍保持关闭
    assert adaptive_weights("SLA 99", 0.0, 0.0)[:2] == (0.0, 0.0)


def test_fuse_routes_records_per_channel_contributions():
    dense = [Hit("c1", "d1", 0.9), Hit("c2", "d2", 0.8)]
    sparse = [Hit("c2", "d2", 1.2)]
    graph = [Hit("c1", "d1", 1.0)]
    expand = [Hit("c3", "d3", 1.0)]

    fused = fuse_routes(
        [dense],
        [sparse],
        rrf_k=60,
        dense_weight=1.0,
        sparse_weight=2.0,
        graph_routes=[graph],
        graph_weight=0.8,
        expand_routes=[expand],
        expand_weight=0.4,
    )
    by_id = {hit.chunk_id: hit for hit in fused}

    assert by_id["c1"].dense_contrib == pytest.approx(1 / 61)
    assert by_id["c1"].graph_contrib == pytest.approx(0.8 / 61)
    assert by_id["c1"].rrf == pytest.approx(1 / 61 + 0.8 / 61)
    assert by_id["c2"].sparse_contrib == pytest.approx(2 / 61)
    assert by_id["c3"].expand_contrib == pytest.approx(0.4 / 61)
    assert by_id["c3"].graph_rank == 1

    payload = by_id["c1"].fused_dict()
    assert set(payload["contributions"]) == {"dense", "sparse", "graph", "expand"}
    assert payload["contributions"]["graph"] == pytest.approx(0.8 / 61, abs=1e-6)


def test_suppress_fused_dedupes_same_parent_and_near_duplicates():
    contents = {
        "c1": {"parent_id": "p1"},
        "c2": {"parent_id": "p1"},
        "c3": {"parent_id": "p3"},
    }
    hits = [
        Hit("c1", "d1", 0.0, snippet="员工出差住宿标准为每晚五百元"),
        Hit("c2", "d2", 0.0, snippet="发票需在行程结束后提交"),
        Hit("c3", "d3", 0.0, snippet="员工出差住宿标准为每晚五百元。"),
    ]

    kept, suppressed = suppress_fused(hits, contents, doc_quota=5, simhash_distance=3)

    assert [hit.chunk_id for hit in kept] == ["c1"]
    reasons = {item["chunkId"]: item for item in suppressed}
    assert reasons["c2"]["reason"] == "duplicate"
    assert reasons["c2"]["duplicateOf"] == "c1"
    assert reasons["c3"]["reason"] == "duplicate"
    assert reasons["c3"]["duplicateOf"] == "c1"


def test_suppress_fused_limits_hits_per_document():
    contents = {f"c{index}": {"parent_id": f"p{index}"} for index in range(1, 5)}
    hits = [
        Hit("c1", "d1", 0.0, snippet="出差住宿标准五百元"),
        Hit("c2", "d1", 0.0, snippet="发票十个工作日内提交"),
        Hit("c3", "d1", 0.0, snippet="固定资产折旧年限"),
        Hit("c4", "d1", 0.0, snippet="员工年假天数规定"),
    ]

    kept, suppressed = suppress_fused(hits, contents, doc_quota=2, simhash_distance=0)

    assert [hit.chunk_id for hit in kept] == ["c1", "c2"]
    assert [item["reason"] for item in suppressed] == ["quota", "quota"]
    assert [item["quota"] for item in suppressed] == [2, 2]


def test_suppress_fused_ignores_empty_snippets_for_similarity():
    hits = [Hit("c1", "d1", 0.0), Hit("c2", "d2", 0.0)]

    kept, suppressed = suppress_fused(hits, {}, doc_quota=5, simhash_distance=3)

    assert [hit.chunk_id for hit in kept] == ["c1", "c2"]
    assert suppressed == []


async def test_retrieve_applies_adaptive_weights_and_reports_them():
    contents = {
        "c1": _content("c1", "d1", "住宿标准说明", "p1"),
        "c2": _content("c2", "d2", "服务等级协议说明", "p2"),
    }

    result = await retrieve(
        "SLA 99.9% 的要求",
        ["kb-1"],
        top_k=2,
        options=_options(fusion_dedupe_enabled=False),
        database=FakeDatabase(contents),
        embedder=FakeEmbedder(),
        qdrant=StaticQdrant([("c1", "d1"), ("c2", "d2")]),
        bm25=StaticBm25([("c2", "d2", 1.2), ("c1", "d1", 0.8)]),
    )

    assert [hit.chunk_id for hit in result.fused] == ["c2", "c1"]
    assert result.fusion["features"] == ["digits", "latin"]
    assert result.fusion["sparseMultiplier"] == pytest.approx(1.4)
    assert result.fused[0].sparse_contrib > result.fused[0].dense_contrib
    assert result.fusion["suppressedCount"] == 0


async def test_retrieve_fusion_switches_restore_m24_ordering():
    contents = {
        "c1": _content("c1", "d1", "住宿标准说明", "p1"),
        "c2": _content("c2", "d2", "服务等级协议说明", "p2"),
    }

    result = await retrieve(
        "SLA 99.9% 的要求",
        ["kb-1"],
        top_k=2,
        options=_options(fusion_adaptive_enabled=False, fusion_dedupe_enabled=False),
        database=FakeDatabase(contents),
        embedder=FakeEmbedder(),
        qdrant=StaticQdrant([("c1", "d1"), ("c2", "d2")]),
        bm25=StaticBm25([("c2", "d2", 1.2), ("c1", "d1", 0.8)]),
    )

    # 关闭增强后严格回到 M24：等权 RRF，平局按稠密排名
    assert [hit.chunk_id for hit in result.fused] == ["c1", "c2"]
    assert result.fusion["features"] == []
    assert result.fusion["denseWeight"] == pytest.approx(1.0)
    assert result.fusion["sparseWeight"] == pytest.approx(1.0)
    assert result.fusion["suppressedCount"] == 0


async def test_retrieve_suppresses_duplicates_and_reports_debug_view():
    contents = {
        "c1": _content("c1", "d1", "员工出差住宿标准为每晚五百元", "p1"),
        "c2": _content("c2", "d2", "发票需在行程结束后提交", "p1"),
        "c3": _content("c3", "d3", "员工出差住宿标准为每晚五百元。", "p3"),
        "c4": _content("c4", "d1", "住宿费用超标准需审批", "p4"),
    }

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(fusion_doc_quota=1),
        database=FakeDatabase(contents),
        embedder=FakeEmbedder(),
        qdrant=StaticQdrant([("c1", "d1"), ("c2", "d2"), ("c3", "d3"), ("c4", "d1")]),
        bm25=StaticBm25(),
    )

    # c2 同父块、c3 近重复、c4 超出单文档配额，均不进入重排候选
    assert [hit.chunk_id for hit in result.fused] == ["c1"]
    suppressed = {item["chunkId"]: item for item in result.fusion["suppressed"]}
    assert suppressed["c2"]["reason"] == "duplicate"
    assert suppressed["c2"]["duplicateOf"] == "c1"
    assert suppressed["c3"]["reason"] == "duplicate"
    assert suppressed["c4"]["reason"] == "quota"
    assert result.fusion["suppressedCount"] == 3
    assert result.to_dict()["fusion"]["suppressedCount"] == 3
    assert [hit.chunk_id for hit in result.reranked] == ["c1"]
