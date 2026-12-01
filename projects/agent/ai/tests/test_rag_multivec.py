"""多向量 / ColBERT 式晚期交互近似（docs/04 §7.19）。"""

from __future__ import annotations

import pytest

from agenthub_ai.rag.embedding import EmbeddingError
from agenthub_ai.rag.qdrant import QdrantError
from agenthub_ai.rag.retrieve.multivec import (
    DocVector,
    build_query_texts,
    collect_documents,
    maxsim_documents,
)
from agenthub_ai.rag.retrieve.service import Hit, RetrievalOptions, fuse_routes, retrieve
from agenthub_ai.settings import RetrievalSettings


class MultiVecDatabase:
    def __init__(self, rows: list[dict]) -> None:
        self.rows = {str(row["chunk_id"]): row for row in rows}

    async def query(self, sql: str, params=()):
        if "level = 0" in sql:
            return []
        if "FROM chunk_meta" in sql:
            return [dict(self.rows[item]) for item in params if item in self.rows]
        if "FROM document" in sql:
            return [{"id": item, "name": "差旅管理制度"} for item in params]
        return []


class VectorEmbedder:
    ready = True
    rerank_ready = True

    def __init__(self, mapping: dict[str, list[float]] | None = None, *, error: Exception | None = None) -> None:
        self.mapping = mapping or {}
        self.error = error
        self.calls: list[list[str]] = []

    async def embed(self, texts):
        self.calls.append(list(texts))
        if self.error is not None:
            raise self.error
        return [self.mapping.get(text, [0.0, 0.0, 1.0]) for text in texts]

    async def rerank(self, query, documents, top_n):
        return [(index, 0.9 - index * 0.05) for index in range(len(documents))]


class VectorQdrant:
    enabled = True

    def __init__(self, rows: list[dict] | None = None, *, error: Exception | None = None) -> None:
        self.rows = rows or []
        self.error = error
        self.with_vector_flags: list[bool] = []

    async def search(self, name, vector, *, kb_id, limit, with_vector=False):
        self.with_vector_flags.append(with_vector)
        if self.error is not None:
            raise self.error
        return [dict(row) for row in self.rows[:limit]]


class NoOpBm25:
    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        return []


def _chunk(chunk_id: str, parent_id: str = "", content: str = "") -> dict:
    return {
        "chunk_id": chunk_id,
        "doc_id": "d-1",
        "parent_id": parent_id,
        "seq": 0,
        "content": content or f"{chunk_id} 正文内容",
        "page_start": 1,
        "level": 1,
        "heading_path": "第三章/差旅",
    }


def _row(chunk_id: str, parent_id: str, vector: list[float], score: float = 0.9) -> dict:
    return {
        "id": chunk_id,
        "score": score,
        "payload": {"chunk_id": chunk_id, "doc_id": "d-1", "parent_id": parent_id},
        "vector": vector,
    }


def _options(**overrides) -> RetrievalOptions:
    base = {
        "rerank_candidates": 5,
        "rerank_min_score": 0.0,
        "candidate_pool": 10,
        "decompose_enabled": False,
        "graph_enabled": False,
        "fusion_adaptive_enabled": False,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


async def _run(
    *,
    query: str = "住宿标准是什么",
    rows: list[dict],
    qdrant_rows: list[dict] | None = None,
    embedder: VectorEmbedder | None = None,
    qdrant: VectorQdrant | None = None,
    **overrides,
):
    return await retrieve(
        query,
        ["kb-1"],
        top_k=2,
        options=_options(**overrides),
        database=MultiVecDatabase(rows),
        embedder=embedder or VectorEmbedder({query: [1.0, 0.0]}),
        qdrant=qdrant or VectorQdrant(qdrant_rows or [_row("c1", "c1", [1.0, 0.0])]),
        bm25=NoOpBm25(),
    )


def test_multivec_settings_default_off():
    cfg = RetrievalSettings()

    assert cfg.multivec_enabled is False
    assert cfg.multivec_max_queries == 4
    assert cfg.multivec_doc_top_k == 20
    assert cfg.multivec_weight == 0.8
    assert cfg.multivec_min_score == 0.0


async def test_multivec_disabled_keeps_m28_behaviour():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})
    qdrant = VectorQdrant([_row("c1", "c1", [1.0, 0.0])])

    result = await _run(rows=[_chunk("c1")], embedder=embedder, qdrant=qdrant)

    info = result.multivec_info
    assert info["enabled"] is False
    assert info["queryCount"] == 0
    assert info["hitCount"] == 0
    assert info["maxsimHits"] == []
    assert True not in qdrant.with_vector_flags
    assert embedder.calls == [["住宿标准是什么"]]
    hit = next(item for item in result.fused if item.chunk_id == "c1")
    assert hit.dense_contrib == pytest.approx(1.0 / 61)
    assert result.timings["multivec"] >= 0


async def test_multivec_enabled_adds_fifth_channel():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})
    qdrant = VectorQdrant([_row("c1", "c1", [1.0, 0.0])])

    result = await _run(rows=[_chunk("c1")], embedder=embedder, qdrant=qdrant, multivec_enabled=True)

    hit = next(item for item in result.fused if item.chunk_id == "c1")
    # 稠密路与多向量路都把贡献记入 dense 通道，但只有稠密路写 denseRank
    assert hit.dense_contrib == pytest.approx((1.0 + 0.8) / 61)
    assert hit.dense_rank == 1
    assert qdrant.with_vector_flags == [False, True]
    assert embedder.calls == [["住宿标准是什么"], ["住宿标准是什么"]]
    assert result.multivec_info["queryCount"] == 1
    assert result.multivec_info["docVectorCount"] == 1
    assert result.multivec_info["maxsimHits"][0]["chunkId"] == "c1"
    assert result.multivec_info["maxsimHits"][0]["queryIndex"] == 0
    assert result.to_dict()["multiVecInfo"]["hitCount"] == 1


async def test_multivec_weight_controls_contribution():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})

    result = await _run(
        rows=[_chunk("c1")],
        embedder=embedder,
        qdrant_rows=[_row("c1", "c1", [1.0, 0.0])],
        multivec_enabled=True,
        multivec_weight=0.5,
    )

    hit = next(item for item in result.fused if item.chunk_id == "c1")
    assert hit.dense_contrib == pytest.approx((1.0 + 0.5) / 61)


async def test_multivec_aggregates_parent_children():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})
    qdrant = VectorQdrant(
        [
            _row("c1", "p1", [1.0, 0.0], score=0.9),
            _row("c2", "p1", [0.0, 1.0], score=0.8),
        ]
    )

    result = await _run(
        rows=[_chunk("c1", "p1"), _chunk("c2", "p1")],
        embedder=embedder,
        qdrant=qdrant,
        multivec_enabled=True,
    )

    info = result.multivec_info
    assert info["docVectorCount"] == 2
    assert info["parentGroups"] == 1
    assert info["hitCount"] == 1
    assert info["maxsimHits"][0] == {
        "chunkId": "c1",
        "score": 1.0,
        "queryIndex": 0,
        "childCount": 2,
    }
    # 父块只输出最佳子切片，避免同父块重复占用融合名额
    assert [hit.chunk_id for hit in result.reranked][:1] in (["c1"], ["c2"])


async def test_multivec_min_score_filters_low_similarity():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})

    result = await _run(
        rows=[_chunk("c1")],
        embedder=embedder,
        qdrant_rows=[_row("c1", "c1", [0.0, 1.0])],
        multivec_enabled=True,
        multivec_min_score=0.5,
    )

    assert result.multivec_info["hitCount"] == 0
    assert result.multivec_info["maxsimHits"] == []
    assert result.multivec_info["parentGroups"] == 1


async def test_multivec_embed_failure_degrades():
    embedder = VectorEmbedder(error=EmbeddingError("boom"))

    result = await _run(rows=[_chunk("c1")], embedder=embedder, multivec_enabled=True)

    assert "multivec_failed" in result.degraded
    assert result.multivec_info["reason"] == "embed_failed"
    assert result.multivec_info["hitCount"] == 0


async def test_multivec_search_failure_degrades():
    qdrant = VectorQdrant(error=QdrantError("boom"))

    result = await _run(rows=[_chunk("c1")], qdrant=qdrant, multivec_enabled=True)

    assert "multivec_failed" in result.degraded
    assert result.multivec_info["reason"] == "search_failed"


async def test_multivec_unavailable_dependency_degrades():
    embedder = VectorEmbedder({"住宿标准是什么": [1.0, 0.0]})
    embedder.ready = False

    result = await _run(rows=[_chunk("c1")], embedder=embedder, multivec_enabled=True)

    assert "multivec_failed" in result.degraded
    assert result.multivec_info["reason"] == "unavailable"


def test_fuse_routes_multivec_merges_into_dense_contribution():
    fused = fuse_routes([], [], multivec_routes=[[Hit("c1", "d-1", 0.9)]], multivec_weight=0.5)

    hit = next(item for item in fused if item.chunk_id == "c1")
    assert hit.dense_contrib == pytest.approx(0.5 / 61)
    assert hit.dense_rank == 0
    assert hit.rrf == pytest.approx(0.5 / 61)


def test_build_query_texts_dedupes_and_limits():
    texts = build_query_texts(
        "住宿标准 是什么",
        ["住宿标准 是什么", "报销流程", ""],
        "住宿标准 是什么 酒店",
        max_queries=3,
    )

    assert texts == ["住宿标准 是什么", "报销流程", "住宿标准 是什么 酒店"]
    assert build_query_texts("q1", ["q2", "q3", "q4"], max_queries=2) == ["q1", "q2"]
    assert build_query_texts("", [], "") == []


def test_maxsim_documents_takes_max_over_queries_and_children():
    documents = [
        DocVector("c1", "d-1", "p1", [1.0, 0.0]),
        DocVector("c2", "d-1", "p1", [0.0, 1.0]),
        DocVector("c3", "d-2", "p2", [1.0, 0.0]),
    ]

    hits, parents = maxsim_documents([[1.0, 0.0], [0.0, 1.0]], documents, limit=5)

    assert parents == 2
    assert {hit.chunk_id for hit in hits} == {"c1", "c3"}
    assert all(hit.score == pytest.approx(1.0) for hit in hits)
    assert hits[0].chunk_id == "c1"

    filtered, _ = maxsim_documents([[1.0, 0.0]], documents, min_score=0.9, limit=5)
    assert [hit.chunk_id for hit in filtered] == ["c1", "c3"]


def test_collect_documents_skips_rows_without_vector():
    documents = collect_documents(
        [
            _row("c1", "p1", [1.0, 0.0]),
            {"payload": {"chunk_id": "c2"}, "vector": []},
            {"payload": {}, "vector": [1.0]},
        ]
    )

    assert [document.chunk_id for document in documents] == ["c1"]
    assert documents[0].parent_id == "p1"
