"""图谱增强深化：多跳扩展、别名归并、置信度过滤与图路加成（docs/04 §7.16）。"""

from __future__ import annotations

import pytest

from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.graph import (
    apply_aliases,
    build_document_graph,
    expand_neighbors,
    query_entities,
)
from agenthub_ai.rag.retrieve.service import Hit, RetrievalOptions, fuse_routes, retrieve


class RecordingDatabase:
    def __init__(self, rows: list[dict] | None = None) -> None:
        self.rows = rows or []
        self.queries: list[tuple[str, list]] = []
        self.executed: list[tuple[str, list]] = []
        self.batches: list[tuple[str, list[tuple]]] = []

    async def query(self, sql: str, params=()):
        self.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [
                {
                    "chunk_id": item,
                    "doc_id": f"d{item[1:]}",
                    "content": f"{item} 内容",
                    "page_start": 1,
                    "parent_id": None,
                    "level": 1,
                    "heading_path": "",
                }
                for item in params
            ]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        return list(self.rows)

    async def execute(self, sql: str, params=()):
        self.executed.append((sql, list(params)))
        return 1

    async def execute_many(self, sql: str, rows):
        self.batches.append((sql, [tuple(row) for row in rows]))
        return len(rows)


def test_apply_aliases_merges_synonyms_and_dedupes():
    names = apply_aliases(["差旅", "住宿", "差旅费", "住宿"], {" 差旅 ": "差旅费"})

    assert names == ["差旅费", "住宿"]


def test_apply_aliases_without_config_keeps_names():
    assert apply_aliases(["住宿", "发票"], None) == ["住宿", "发票"]
    assert apply_aliases(["住宿", "发票"], {}) == ["住宿", "发票"]


async def test_build_document_graph_applies_aliases_and_frequency_weight():
    database = RecordingDatabase()
    chunks = [
        {"chunk_id": "c1", "content": "差旅报销流程"},
        {"chunk_id": "c2", "content": "差旅费报销时限"},
    ]

    await build_document_graph(
        database,
        kb_id="kb-1",
        doc_id="d1",
        index_version=1,
        chunks=chunks,
        aliases={"差旅": "差旅费"},
    )

    _, entity_rows = database.batches[0]
    names = {row[0]: row[2] for row in entity_rows}
    _, link_rows = database.batches[1]
    # 别名合并后两个切片共享同一实体，频次为 2，权重按 0.6 + 0.1×2 计算
    assert "差旅" not in names.values()
    assert {name for name in names.values() if name == "差旅费"} == {"差旅费"}
    merged_weight = {row[5] for row in link_rows if names[row[1]] == "差旅费"}
    assert merged_weight == {0.8}
    assert {row[0] for row in link_rows if names[row[1]] == "差旅费"} == {"c1", "c2"}


async def test_query_entities_filters_by_min_weight():
    database = RecordingDatabase(rows=[{"chunk_id": "c9", "doc_id": "d9", "matched": 2}])

    await query_entities(database, ["住宿"], ["kb-1"], limit=5, min_weight=0.8)

    sql, params = database.queries[0]
    assert "ce.weight >= %s" in sql
    assert params == ["kb-1", "住宿", "kb-1", 0.8, 5]


async def test_expand_neighbors_filters_by_min_weight():
    database = RecordingDatabase(rows=[{"chunk_id": "c3", "doc_id": "d3", "shared": 1}])

    await expand_neighbors(database, ["c1"], ["kb-1"], limit=4, min_weight=0.7)

    sql, params = database.queries[0]
    assert "ce2.weight >= %s" in sql
    assert params == ["c1", "kb-1", 0.7, 1, 4]


async def test_graph_filters_are_absent_by_default():
    database = RecordingDatabase(rows=[{"chunk_id": "c9", "doc_id": "d9", "matched": 1}])

    await query_entities(database, ["住宿"], ["kb-1"], limit=5)
    await expand_neighbors(database, ["c1"], ["kb-1"], limit=4)

    assert all("weight >=" not in sql for sql, _ in database.queries)
    assert database.queries[0][1] == ["kb-1", "住宿", "kb-1", 5]
    assert database.queries[1][1] == ["c1", "kb-1", 1, 4]


def test_fuse_routes_graph_bonus_boosts_more_matched_chunks():
    graph = [Hit("c1", "d1", 1.0), Hit("c2", "d2", 3.0)]

    fused = fuse_routes([], [], graph_routes=[graph], graph_weight=0.0, graph_bonus=0.5)

    assert [hit.chunk_id for hit in fused] == ["c2", "c1"]
    assert fused[0].graph_contrib == pytest.approx(0.5)
    assert fused[1].graph_contrib == pytest.approx(0.5 / 3)


def test_fuse_routes_without_bonus_keeps_rank_order():
    graph = [Hit("c1", "d1", 1.0), Hit("c2", "d2", 3.0)]

    fused = fuse_routes([], [], graph_routes=[graph], graph_weight=1.0)

    assert [hit.chunk_id for hit in fused] == ["c1", "c2"]
    assert fused[0].graph_contrib == pytest.approx(1 / 61)


def test_fuse_routes_applies_expand_weight_per_hop():
    hop1 = [Hit("c1", "d1", 2.0)]
    hop2 = [Hit("c2", "d2", 1.0)]

    fused = fuse_routes([], [], expand_routes=[hop1, hop2], expand_weights=[0.4, 0.2], rrf_k=60)
    by_id = {hit.chunk_id: hit for hit in fused}

    assert by_id["c1"].expand_contrib == pytest.approx(0.4 / 61)
    assert by_id["c2"].expand_contrib == pytest.approx(0.2 / 61)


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


async def test_retrieve_supports_two_hop_expansion():
    database = RecordingDatabase()
    expand_calls: list[list] = []

    async def query(sql: str, params=()):
        database.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [
                {
                    "chunk_id": item,
                    "doc_id": f"d{item[1:]}",
                    "content": f"{item} 内容",
                    "page_start": 1,
                    "parent_id": None,
                    "level": 1,
                    "heading_path": "",
                }
                for item in params
            ]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        if "FROM rag_chunk_entity ce1" in sql:
            expand_calls.append(list(params))
            if len(expand_calls) == 1:
                return [{"chunk_id": "c7", "doc_id": "d7", "shared": 1}]
            # 第二跳会返回种子 c1，应在应用层被排除
            return [
                {"chunk_id": "c8", "doc_id": "d8", "shared": 1},
                {"chunk_id": "c1", "doc_id": "d1", "shared": 1},
            ]
        return []

    database.query = query

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=_options(graph_expand_hops=2),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert [hit.chunk_id for hit in result.graph_expanded] == ["c7", "c8"]
    assert result.graph_info["hopCounts"] == [1, 1]
    assert len(expand_calls) == 2
    assert expand_calls[1][0] == "c7"
    # 第二跳按 decay^2 衰减
    assert {hit.chunk_id: hit.score for hit in result.graph_expanded} == {"c7": 0.5, "c8": 0.25}


async def test_retrieve_default_options_match_m24_behaviour():
    database = RecordingDatabase()

    async def query(sql: str, params=()):
        database.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [
                {
                    "chunk_id": item,
                    "doc_id": f"d{item[1:]}",
                    "content": f"{item} 内容",
                    "page_start": 1,
                    "parent_id": None,
                    "level": 1,
                    "heading_path": "",
                }
                for item in params
            ]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        if "FROM rag_chunk_entity ce1" in sql:
            return []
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

    assert result.graph_info == {
        "enabled": True,
        "hops": 1,
        "hopCounts": [0],
        "minWeight": 0.0,
        "aliasCount": 0,
        "bonus": 0.0,
    }
    assert all("weight >=" not in sql for sql, _ in database.queries)


async def test_retrieve_applies_aliases_and_graph_bonus():
    database = RecordingDatabase()

    async def query(sql: str, params=()):
        database.queries.append((sql, list(params)))
        if "FROM chunk_meta" in sql:
            return [
                {
                    "chunk_id": item,
                    "doc_id": f"d{item[1:]}",
                    "content": f"{item} 内容",
                    "page_start": 1,
                    "parent_id": None,
                    "level": 1,
                    "heading_path": "",
                }
                for item in params
            ]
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
        options=_options(graph_entity_aliases={"住宿": "住宿标准"}, graph_bonus=0.5),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert result.graph_entities[0] == "住宿标准"
    assert result.graph_info["aliasCount"] == 1
    assert result.graph_info["bonus"] == 0.5
    fused = {hit.chunk_id: hit for hit in result.fused}
    assert fused["c9"].graph_contrib > 0
