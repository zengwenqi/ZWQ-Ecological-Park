"""分层检索：父块层聚合 + 父块内兄弟切片补齐（docs/04 §7.17）。"""

from __future__ import annotations

import pytest

from agenthub_ai.infra.db import DatabaseUnavailable
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve
from agenthub_ai.settings import RetrievalSettings


class LayerDatabase:
    """按 SQL 形态返回切片正文与兄弟切片，便于断言分层补全行为。"""

    def __init__(self, rows: list[dict], siblings: list[dict] | None = None) -> None:
        self.rows = {str(row["chunk_id"]): row for row in rows}
        self.siblings = siblings or []
        self.queries: list[tuple[str, list]] = []
        self.fail_siblings = False

    async def query(self, sql: str, params=()):
        self.queries.append((sql, list(params)))
        if "parent_id IN" in sql:
            if self.fail_siblings:
                raise DatabaseUnavailable("db down")
            parents = set(params)
            return [dict(row) for row in self.siblings if str(row["parent_id"]) in parents]
        if "FROM chunk_meta" in sql:
            return [dict(self.rows[item]) for item in params if item in self.rows]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        return []


class FakeEmbedder:
    ready = True
    rerank_ready = True

    async def embed(self, texts):
        return [[1.0, 0.0, 0.0] for _ in texts]

    async def rerank(self, query, documents, top_n):
        return [(index, 0.9 - index * 0.1) for index in range(len(documents))]


class FakeQdrant:
    enabled = True

    def __init__(self, hits: list[dict]) -> None:
        self.hits = hits

    async def search(self, name, vector, *, kb_id, limit):
        return [
            {
                "id": item["chunk_id"],
                "score": item["score"],
                "payload": {"chunk_id": item["chunk_id"], "doc_id": item["doc_id"]},
            }
            for item in self.hits[:limit]
        ]


class FakeBm25:
    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        return []


def _chunk(chunk_id: str, parent_id: str, seq: int, doc_id: str | None = None) -> dict:
    return {
        "chunk_id": chunk_id,
        "doc_id": doc_id or f"d-{chunk_id}",
        "parent_id": parent_id,
        "seq": seq,
        "content": f"{chunk_id} 正文内容",
        "page_start": 1,
        "level": 1,
        "heading_path": "第一章/住宿",
    }


def _options(**overrides) -> RetrievalOptions:
    base = {
        "rerank_candidates": 5,
        "rerank_min_score": 0.2,
        "candidate_pool": 10,
        "graph_expand_limit": 5,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


async def _run(database, *, hits: list[dict], top_k: int = 3, **overrides):
    return await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=top_k,
        options=_options(**overrides),
        database=database,
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(hits),
        bm25=FakeBm25(),
    )


def test_layer_settings_default_off():
    cfg = RetrievalSettings()

    assert cfg.layer_enabled is False
    assert cfg.layer_parent_top_k == 5
    assert cfg.layer_sibling_limit == 1
    assert cfg.layer_sibling_weight == 0.4


async def test_layer_disabled_keeps_m26_behaviour():
    rows = [_chunk("c1", "p1", 0), _chunk("c2", "p1", 1)]
    database = LayerDatabase(rows, siblings=rows)
    hits = [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]

    result = await _run(database, hits=hits)

    assert result.layer_info == {
        "enabled": False,
        "parentTopK": 5,
        "parentCount": 0,
        "selectedParentCount": 0,
        "siblingLimit": 1,
        "siblingWeight": 0.4,
        "siblingCount": 0,
        "parents": [],
    }
    assert all("parent_id IN" not in sql for sql, _ in database.queries)
    assert set(result.to_dict()["fused"][0]["contributions"]) == {
        "dense",
        "sparse",
        "graph",
        "expand",
    }


async def test_layer_aggregates_parents_by_best_child():
    rows = [_chunk("c1", "p1", 0), _chunk("c2", "p1", 1), _chunk("c3", "p2", 0)]
    database = LayerDatabase(rows, siblings=rows)
    hits = [
        {"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9},
        {"chunk_id": "c2", "doc_id": "d-c2", "score": 0.7},
        {"chunk_id": "c3", "doc_id": "d-c3", "score": 0.5},
    ]

    result = await _run(database, hits=hits, layer_enabled=True)

    info = result.layer_info
    assert info["enabled"] is True
    assert info["parentCount"] == 2
    assert info["selectedParentCount"] == 2
    assert [item["parentId"] for item in info["parents"]] == ["p1", "p2"]
    assert [item["childHits"] for item in info["parents"]] == [2, 1]
    # p1 的兄弟 c2 在抑制后被补齐，p2 只剩 c3 无兄弟可补
    assert [item["siblings"] for item in info["parents"]] == [1, 0]
    assert info["siblingCount"] == 1
    assert "c2" in {hit.chunk_id for hit in result.fused}


async def test_layer_picks_nearest_siblings_with_limit():
    rows = [
        _chunk("c0", "p1", 0),
        _chunk("c1", "p1", 1),
        _chunk("c2", "p1", 2),
        _chunk("c3", "p1", 3),
    ]
    database = LayerDatabase(rows, siblings=rows)
    hits = [{"chunk_id": "c2", "doc_id": "d-c2", "score": 0.9}]

    result = await _run(database, hits=hits, layer_enabled=True, layer_sibling_limit=2)

    added = {hit.chunk_id for hit in result.fused} - {"c2"}
    # 以命中切片 seq=2 为锚点，取距离最近的 c1 与 c3
    assert added == {"c1", "c3"}
    assert result.layer_info["siblingCount"] == 2


async def test_layer_sibling_score_uses_parent_best_and_weight():
    rows = [_chunk("c1", "p1", 0), _chunk("c2", "p1", 1)]
    database = LayerDatabase(rows, siblings=rows)
    hits = [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]

    result = await _run(database, hits=hits, layer_enabled=True, layer_sibling_weight=0.4)

    by_id = {hit.chunk_id: hit for hit in result.fused}
    expected = round(by_id["c1"].rrf * 0.4, 6)
    assert by_id["c2"].rrf == pytest.approx(expected)
    assert by_id["c2"].expand_contrib == pytest.approx(expected)


async def test_layer_respects_parent_top_k():
    rows = [
        _chunk("c1", "p1", 0),
        _chunk("c2", "p2", 0),
    ]
    database = LayerDatabase(rows, siblings=rows)
    hits = [
        {"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9},
        {"chunk_id": "c2", "doc_id": "d-c2", "score": 0.5},
    ]

    result = await _run(database, hits=hits, layer_enabled=True, layer_parent_top_k=1)

    assert result.layer_info["parentCount"] == 2
    assert result.layer_info["selectedParentCount"] == 1
    assert [item["parentId"] for item in result.layer_info["parents"]] == ["p1"]


async def test_layer_skips_hits_without_parent():
    rows = [_chunk("c1", "", 0)]
    database = LayerDatabase(rows, siblings=rows)
    hits = [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]

    result = await _run(database, hits=hits, layer_enabled=True)

    assert result.layer_info["parentCount"] == 0
    assert result.layer_info["parents"] == []
    assert all("parent_id IN" not in sql for sql, _ in database.queries)


async def test_layer_zero_sibling_limit_disables_completion():
    rows = [_chunk("c1", "p1", 0), _chunk("c2", "p1", 1)]
    database = LayerDatabase(rows, siblings=rows)
    hits = [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]

    result = await _run(database, hits=hits, layer_enabled=True, layer_sibling_limit=0)

    assert result.layer_info["siblingCount"] == 0
    assert [hit.chunk_id for hit in result.fused] == ["c1"]


async def test_layer_database_failure_degrades():
    rows = [_chunk("c1", "p1", 0), _chunk("c2", "p1", 1)]
    database = LayerDatabase(rows, siblings=rows)
    database.fail_siblings = True
    hits = [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]

    result = await _run(database, hits=hits, layer_enabled=True)

    assert "layer_failed" in result.degraded
    assert result.layer_info["siblingCount"] == 0
    assert [hit.chunk_id for hit in result.fused] == ["c1"]
