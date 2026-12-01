"""实体图谱：抽取、入库构建、图路由与一跳扩展（docs/04 §7.14）。"""

from __future__ import annotations

import pytest

from agenthub_ai.infra.db import DatabaseUnavailable
from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.graph import (
    build_document_graph,
    entity_id,
    expand_neighbors,
    extract_entities,
    query_entities,
)
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve

CHUNKS = [
    {"chunk_id": "c1", "content": "员工出差住宿标准为每晚五百元"},
    {"chunk_id": "c2", "content": "发票需在行程结束后提交"},
]


class RecordingDatabase:
    def __init__(self, rows: list[dict] | None = None, *, fail_graph: bool = False) -> None:
        self.rows = rows or []
        self.fail_graph = fail_graph
        self.queries: list[tuple[str, list]] = []
        self.executed: list[tuple[str, list]] = []
        self.batches: list[tuple[str, list[tuple]]] = []

    async def query(self, sql: str, params=()):
        self.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [{"chunk_id": item, "doc_id": "d1", "content": "切片内容", "page_start": 1,
                     "parent_id": None, "level": 1, "heading_path": ""} for item in params]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        if self.fail_graph:
            raise DatabaseUnavailable("graph db down")
        return list(self.rows)

    async def execute(self, sql: str, params=()):
        self.executed.append((sql, list(params)))
        return 1

    async def execute_many(self, sql: str, rows):
        self.batches.append((sql, [tuple(row) for row in rows]))
        return len(rows)


def test_extract_entities_keeps_domain_terms_and_filters_stopwords():
    names = extract_entities("出差住宿标准和发票提交时限分别是什么？")

    assert names == ["出差", "住宿", "标准", "发票", "时限"]


def test_extract_entities_dedupes_and_caps_routes():
    names = extract_entities("住宿标准 住宿标准 发票时限", max_entities=2)

    assert len(names) == 2
    assert names == ["住宿", "标准"]


def test_entity_id_is_deterministic_and_scoped_by_kb():
    first = entity_id("kb-1", "住宿标准")
    second = entity_id("kb-1", "住宿标准")

    assert first == second
    assert len(first) == 26
    assert first != entity_id("kb-2", "住宿标准")


async def test_build_document_graph_writes_entities_and_edges():
    database = RecordingDatabase()

    entity_count, link_count = await build_document_graph(
        database, kb_id="kb-1", doc_id="d1", index_version=2, chunks=CHUNKS
    )

    assert entity_count > 0
    assert link_count == entity_count
    # 先清理旧边，保证重新索引幂等
    assert "DELETE FROM rag_chunk_entity" in database.executed[0][0]
    assert database.executed[0][1] == ["kb-1", "d1", 2]
    entity_sql, entity_rows = database.batches[0]
    assert "INSERT INTO rag_entity" in entity_sql
    assert {row[1] for row in entity_rows} == {"kb-1"}
    link_sql, link_rows = database.batches[1]
    assert "INSERT INTO rag_chunk_entity" in link_sql
    assert {row[0] for row in link_rows} <= {"c1", "c2"}
    assert all(row[3:5] == ("d1", 2) for row in link_rows)


async def test_build_document_graph_skips_when_no_entities():
    database = RecordingDatabase()

    counts = await build_document_graph(
        database,
        kb_id="kb-1",
        doc_id="d1",
        index_version=1,
        chunks=[{"chunk_id": "c1", "content": "什么 怎么 如何"}],
    )

    assert counts == (0, 0)
    assert len(database.executed) == 1
    assert database.batches == []


async def test_query_entities_maps_rows_and_binds_scope_params():
    database = RecordingDatabase(rows=[{"chunk_id": "c9", "doc_id": "d9", "matched": 2}])

    hits = await query_entities(database, ["住宿", "发票"], ["kb-1"], limit=5)

    assert [(hit.chunk_id, hit.doc_id, hit.score) for hit in hits] == [("c9", "d9", 2.0)]
    sql, params = database.queries[0]
    assert "FROM rag_chunk_entity ce" in sql
    assert params == ["kb-1", "住宿", "发票", "kb-1", 5]


async def test_query_entities_returns_empty_without_scopes():
    database = RecordingDatabase(rows=[{"chunk_id": "c9", "doc_id": "d9", "matched": 2}])

    assert await query_entities(database, ["住宿"], [], limit=5) == []
    assert database.queries == []


async def test_expand_neighbors_maps_rows_and_min_shared():
    database = RecordingDatabase(rows=[{"chunk_id": "c3", "doc_id": "d3", "shared": 2}])

    hits = await expand_neighbors(database, ["c1"], ["kb-1"], limit=4, min_shared=2)

    assert [(hit.chunk_id, hit.score) for hit in hits] == [("c3", 2.0)]
    sql, params = database.queries[0]
    assert "FROM rag_chunk_entity ce1" in sql
    assert params == ["c1", "kb-1", 2, 4]


class FakeEmbedder:
    ready = True
    rerank_ready = True

    async def embed(self, texts):
        return [[1.0, 0.0, 0.0] for _ in texts]

    async def rerank(self, query, documents, top_n):
        return [(index, 0.9 - index * 0.1) for index in range(len(documents))]


class FakeQdrant:
    enabled = True

    async def search(self, name, vector, *, kb_id, limit):
        return [
            {"id": "p1", "score": 0.82, "payload": {"chunk_id": "c1", "doc_id": "d1"}},
            {"id": "p2", "score": 0.61, "payload": {"chunk_id": "c2", "doc_id": "d2"}},
        ]


class FakeBm25:
    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        return [Bm25Hit("c2", "d2", 1.2)]


def _options(**overrides) -> RetrievalOptions:
    base = {
        "rerank_candidates": 5,
        "rerank_min_score": 0.2,
        "candidate_pool": 10,
        "graph_expand_seeds": 3,
        "graph_expand_limit": 5,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


async def test_retrieve_adds_graph_route_into_fusion():
    database = RecordingDatabase()

    async def query(sql: str, params=()):
        if "FROM chunk_meta" in sql:
            return [{"chunk_id": item, "doc_id": f"d{item[1:]}", "content": f"{item} 内容",
                     "page_start": 1, "parent_id": None, "level": 1, "heading_path": ""} for item in params]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        if "JOIN rag_entity" in sql:
            return [{"chunk_id": "c9", "doc_id": "d9", "matched": 2}]
        return []

    database.query = query

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert result.graph_entities == ["住宿", "标准"]
    assert [hit.chunk_id for hit in result.graph] == ["c9"]
    assert result.timings["graph"] >= 0
    fused = {hit.chunk_id: hit for hit in result.fused}
    assert fused["c9"].graph_rank == 1
    assert result.graph_expanded == []


async def test_retrieve_marks_graph_failed_without_blocking_recall():
    async def query(sql: str, params=()):
        if "FROM chunk_meta" in sql:
            return [{"chunk_id": item, "doc_id": f"d{item[1:]}", "content": f"{item} 内容",
                     "page_start": 1, "parent_id": None, "level": 1, "heading_path": ""} for item in params]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        raise DatabaseUnavailable("graph db down")

    database = RecordingDatabase()
    database.query = query

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert "graph_failed" in result.degraded
    assert result.graph == []
    assert [hit.chunk_id for hit in result.fused] == ["c2", "c1"]


async def test_retrieve_skips_graph_when_disabled():
    database = RecordingDatabase()

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(graph_enabled=False),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert result.graph_entities == []
    assert result.graph == []
    assert "graph_failed" not in result.degraded
    assert result.timings["graph"] >= 0
    assert not any("rag_chunk_entity" in sql for sql, _ in database.queries)


async def test_retrieve_expands_neighbors_from_fused_head():
    database = RecordingDatabase()

    async def query(sql: str, params=()):
        database.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [{"chunk_id": item, "doc_id": f"d{item[1:]}", "content": f"{item} 内容",
                     "page_start": 1, "parent_id": None, "level": 1, "heading_path": ""} for item in params]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        if "FROM rag_chunk_entity ce1" in sql:
            return [{"chunk_id": "c7", "doc_id": "d7", "shared": 1}]
        return []

    database.query = query

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert [hit.chunk_id for hit in result.graph_expanded] == ["c7"]
    # 扩展路按衰减权重并入融合，独立记录 graphRank
    assert {hit.chunk_id for hit in result.fused} >= {"c7"}
    fused = {hit.chunk_id: hit for hit in result.fused}
    assert fused["c7"].graph_rank == 1
    expand_calls = [params for sql, params in database.queries if "FROM rag_chunk_entity ce1" in sql]
    assert expand_calls and expand_calls[0][-3:] == ["kb-1", 1, 5]


async def test_fuse_prefers_graph_only_hit_when_weights_are_zeroed():
    from agenthub_ai.rag.retrieve.service import Hit, fuse_routes

    graph_hits = [Hit("c9", "d9", 2.0, graph_rank=1)]
    fused = fuse_routes([], [], graph_routes=[graph_hits], graph_weight=1.0)

    assert [hit.chunk_id for hit in fused] == ["c9"]
    assert fused[0].graph_rank == 1
    assert fused[0].score == pytest.approx(1 / 61)
