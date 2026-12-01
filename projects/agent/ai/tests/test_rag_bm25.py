"""bm25s 分片：构建、持久化、检索与版本发现。"""

from __future__ import annotations

from agenthub_ai.rag.bm25_index import Bm25Store, tokenize


def _chunks(doc_id: str, rows: list[tuple[str, str]]) -> list[dict]:
    return [{"chunk_id": chunk_id, "doc_id": doc_id, "content": content} for chunk_id, content in rows]


def test_tokenize_drops_punctuation():
    tokens = tokenize("员工出差，住宿标准是多少？")

    assert "住宿" in tokens
    assert "，" not in tokens


def test_build_and_search(tmp_path):
    store = Bm25Store(tmp_path)
    store.build_shard("kb-1", 3, "doc-1", _chunks("doc-1", [("c1", "员工出差住宿标准为每晚五百元")]))
    store.build_shard("kb-1", 3, "doc-2", _chunks("doc-2", [("c2", "报销需要提供发票和行程单")]))

    hits = store.search("kb-1", "住宿标准", 5)

    assert hits
    assert hits[0].chunk_id == "c1"
    assert hits[0].doc_id == "doc-1"
    assert store.active_version("kb-1") == 3
    assert store.has_shards("kb-1", 3)


def test_search_without_index_returns_empty(tmp_path):
    store = Bm25Store(tmp_path)

    assert store.search("kb-missing", "住宿标准", 5) == []
    assert store.active_version("kb-missing") is None
