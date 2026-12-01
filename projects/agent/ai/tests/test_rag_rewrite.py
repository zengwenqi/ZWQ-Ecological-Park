"""查询改写与同义词扩展（docs/04 §7.2、§7.18）。"""

from __future__ import annotations

from types import SimpleNamespace

import pytest

from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.retrieve.rewrite import (
    RewriteCache,
    expand_synonyms,
    needs_rewrite,
    parse_llm_rewrite,
)
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve
from agenthub_ai.settings import RetrievalSettings


class RewriteDatabase:
    def __init__(self, rows: list[dict]) -> None:
        self.rows = {str(row["chunk_id"]): row for row in rows}

    async def query(self, sql: str, params=()):
        if "level = 0" in sql:
            return []
        if "FROM chunk_meta" in sql:
            return [dict(self.rows[item]) for item in params if item in self.rows]
        if "FROM document" in sql:
            return [{"id": item, "name": "员工手册"} for item in params]
        return []


class FakeEmbedder:
    ready = True
    rerank_ready = True

    def __init__(self) -> None:
        self.embed_queries: list[list[str]] = []
        self.rerank_queries: list[str] = []

    async def embed(self, texts):
        self.embed_queries.append(list(texts))
        return [[1.0, 0.0, 0.0] for _ in texts]

    async def rerank(self, query, documents, top_n):
        self.rerank_queries.append(query)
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
    def __init__(self, mapping: dict[str, list[Bm25Hit]] | None = None) -> None:
        self.mapping = mapping or {}
        self.queries: list[str] = []

    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        self.queries.append(query)
        for marker, hits in self.mapping.items():
            if marker in query:
                return hits[:top_k]
        return []


class FakeLlm:
    available = True

    def __init__(self, text: str = "", *, error: Exception | None = None) -> None:
        self.text = text
        self.error = error
        self.calls = 0

    async def complete_chat(self, messages, **kwargs):
        self.calls += 1
        if self.error is not None:
            raise self.error
        return SimpleNamespace(text=self.text)


def _chunk(chunk_id: str, doc_id: str | None = None) -> dict:
    return {
        "chunk_id": chunk_id,
        "doc_id": doc_id or f"d-{chunk_id}",
        "parent_id": "",
        "seq": 0,
        "content": f"{chunk_id} 正文内容",
        "page_start": 1,
        "level": 1,
        "heading_path": "第一章/住宿",
    }


def _options(**overrides) -> RetrievalOptions:
    base = {
        "rerank_candidates": 5,
        "rerank_min_score": 0.0,
        "candidate_pool": 10,
        "decompose_enabled": False,
        "graph_enabled": False,
        "fusion_adaptive_enabled": False,
        "rewrite_enabled": True,
        "rewrite_llm_enabled": True,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


async def _run(
    *,
    query: str,
    rows: list[dict],
    hits: list[dict] | None = None,
    history: list[str] | None = None,
    llm: FakeLlm | None = None,
    bm25: FakeBm25 | None = None,
    embedder: FakeEmbedder | None = None,
    **overrides,
):
    return await retrieve(
        query,
        ["kb-1"],
        top_k=2,
        options=_options(**overrides),
        database=RewriteDatabase(rows),
        embedder=embedder or FakeEmbedder(),
        qdrant=FakeQdrant(hits or [{"chunk_id": "c1", "doc_id": "d-c1", "score": 0.9}]),
        bm25=bm25 or FakeBm25(),
        llm=llm,
        history=history or [],
    )


def test_rewrite_settings_default_off():
    cfg = RetrievalSettings()

    assert cfg.rewrite_enabled is False
    assert cfg.rewrite_llm_enabled is False
    assert cfg.rewrite_min_chars == 12
    assert cfg.rewrite_max_multiplier == 2.0
    assert cfg.synonym_enabled is True
    assert cfg.synonym_weight == 0.6


async def test_rewrite_disabled_keeps_m27_behaviour():
    bm25 = FakeBm25()
    embedder = FakeEmbedder()

    result = await _run(
        query="住宿标准是什么",
        rows=[_chunk("c1")],
        bm25=bm25,
        embedder=embedder,
        rewrite_enabled=False,
        synonym_map={"住宿": ["酒店"]},
    )

    assert result.rewritten == "住宿标准是什么"
    assert result.rewrite_info["enabled"] is False
    assert result.rewrite_info["method"] == "none"
    assert result.rewrite_info["synonymTerms"] == []
    assert bm25.queries == ["住宿标准是什么"]
    assert embedder.embed_queries == [["住宿标准是什么"]]
    assert result.timings["rewrite"] >= 0
    assert result.timings["synonym"] >= 0


async def test_rewrite_uses_llm_for_pronoun_with_history():
    llm = FakeLlm('{"rewritten":"差旅住宿标准是多少","keywords":["差旅"]}')
    embedder = FakeEmbedder()

    result = await _run(
        query="它的标准是多少",
        rows=[_chunk("c1")],
        history=["差旅住宿标准是什么"],
        llm=llm,
        embedder=embedder,
    )

    assert llm.calls == 1
    assert result.rewritten == "差旅住宿标准是多少"
    assert result.rewrite_info["triggered"] is True
    assert result.rewrite_info["method"] == "llm"
    assert result.rewrite_info["keywords"] == ["差旅"]
    assert result.rewrite_info["cacheHit"] is False
    # 分解、稠密与重排均使用改写后问题
    assert result.sub_queries == ["差旅住宿标准是多少"]
    assert embedder.embed_queries == [["差旅住宿标准是多少"]]
    assert embedder.rerank_queries == ["差旅住宿标准是多少"]


async def test_rewrite_skips_long_question_without_pronoun():
    llm = FakeLlm('{"rewritten":"不应使用","keywords":[]}')

    result = await _run(
        query="一线城市员工出差住宿标准是多少元",
        rows=[_chunk("c1")],
        history=["差旅住宿标准是什么"],
        llm=llm,
    )

    assert llm.calls == 0
    assert result.rewrite_info["triggered"] is False
    assert result.rewrite_info["method"] == "none"
    assert result.rewritten == "一线城市员工出差住宿标准是多少元"


async def test_rewrite_short_question_without_history_skips():
    llm = FakeLlm('{"rewritten":"不应使用","keywords":[]}')

    result = await _run(query="住宿标准", rows=[_chunk("c1")], llm=llm)

    assert llm.calls == 0
    assert result.rewrite_info["triggered"] is False


async def test_rewrite_llm_failure_falls_back_to_original():
    llm = FakeLlm(error=RuntimeError("timeout"))

    result = await _run(
        query="它的期限是多久",
        rows=[_chunk("c1")],
        history=["年假期限是多久"],
        llm=llm,
    )

    assert result.rewritten == "它的期限是多久"
    assert result.rewrite_info["method"] == "none"
    assert "rewrite_failed" in result.degraded


async def test_rewrite_invalid_output_falls_back():
    llm = FakeLlm("这不是 JSON")

    result = await _run(
        query="它适用于谁",
        rows=[_chunk("c1")],
        history=["差旅制度适用于谁"],
        llm=llm,
    )

    assert result.rewritten == "它适用于谁"
    assert "rewrite_failed" in result.degraded


async def test_rewrite_rejects_overlong_output():
    llm = FakeLlm('{"rewritten":"这里是被模型严重扩写且超过原问题两倍长度的改写结果内容","keywords":[]}')

    result = await _run(
        query="它呢",
        rows=[_chunk("c1")],
        history=["差旅住宿标准是什么"],
        llm=llm,
        rewrite_min_chars=12,
    )

    assert result.rewritten == "它呢"
    assert "rewrite_failed" in result.degraded


async def test_synonym_expansion_adds_sparse_route():
    bm25 = FakeBm25({"酒店": [Bm25Hit("c9", "d-c9", 0.7)]})

    result = await _run(
        query="住宿标准是什么",
        rows=[_chunk("c1"), _chunk("c9")],
        bm25=bm25,
        rewrite_llm_enabled=False,
        synonym_map={"住宿": ["酒店", "住宿费"]},
    )

    assert result.rewrite_info["synonymMatched"] == ["住宿"]
    assert result.rewrite_info["synonymTerms"] == ["酒店", "住宿费"]
    assert result.rewrite_info["expansionQuery"] == "住宿标准是什么 酒店 住宿费"
    assert result.rewrite_info["synonymHits"] == 1
    assert "c9" in {hit.chunk_id for hit in result.fused}
    assert bm25.queries == ["住宿标准是什么", "住宿标准是什么 酒店 住宿费"]


async def test_synonym_weight_controls_expand_contribution():
    bm25 = FakeBm25({"酒店": [Bm25Hit("c9", "d-c9", 0.7)]})

    result = await _run(
        query="住宿标准是什么",
        rows=[_chunk("c9")],
        bm25=bm25,
        rewrite_llm_enabled=False,
        synonym_map={"住宿": ["酒店"]},
        synonym_weight=0.6,
    )

    hit = next(item for item in result.fused if item.chunk_id == "c9")
    assert hit.rrf == pytest.approx(0.6 / 61)
    assert hit.expand_contrib == pytest.approx(0.6 / 61)


async def test_synonym_disabled_skips_expansion_route():
    bm25 = FakeBm25({"酒店": [Bm25Hit("c9", "d-c9", 0.7)]})

    result = await _run(
        query="住宿标准是什么",
        rows=[_chunk("c1")],
        bm25=bm25,
        rewrite_llm_enabled=False,
        synonym_enabled=False,
        synonym_map={"住宿": ["酒店"]},
    )

    assert result.rewrite_info["synonymTerms"] == []
    assert bm25.queries == ["住宿标准是什么"]


async def test_rewrite_cache_hit_skips_second_llm_call():
    llm = FakeLlm('{"rewritten":"费用报销需要哪些材料","keywords":[]}')

    first = await _run(
        query="它需要哪些材料",
        rows=[_chunk("c1")],
        history=["费用报销流程是什么"],
        llm=llm,
    )
    second = await _run(
        query="它需要哪些材料",
        rows=[_chunk("c1")],
        history=["费用报销流程是什么"],
        llm=llm,
    )

    assert llm.calls == 1
    assert first.rewrite_info["cacheHit"] is False
    assert second.rewrite_info["cacheHit"] is True
    assert second.rewritten == "费用报销需要哪些材料"


def test_needs_rewrite_triggers():
    assert needs_rewrite("它的标准是多少", [], min_chars=12) is True
    assert needs_rewrite("住宿标准", ["差旅住宿标准"], min_chars=12) is True
    assert needs_rewrite("住宿标准", [], min_chars=12) is False
    assert needs_rewrite("一线城市员工出差住宿标准是多少元", ["历史"], min_chars=12) is False


def test_parse_llm_rewrite_rejects_invalid_payloads():
    assert parse_llm_rewrite("不是 JSON", original="q", max_chars=10) is None
    assert parse_llm_rewrite('{"rewritten":""}', original="q", max_chars=10) is None
    assert parse_llm_rewrite('{"rewritten":"abcdefghijk"}', original="q", max_chars=10) is None

    parsed = parse_llm_rewrite(
        '```json\n{"rewritten":"差旅住宿标准","keywords":["差旅","差旅"," 住宿 "]}```',
        original="它呢",
        max_chars=20,
    )
    assert parsed == ("差旅住宿标准", ["差旅", "住宿"])


def test_expand_synonyms_dedupes_and_limits():
    terms, matched = expand_synonyms(
        "住宿费报销",
        {"住宿": ["酒店", "住宿费", "酒店"], "报销": ["报账", "费用报销"]},
        limit=3,
    )

    assert matched == ["住宿", "报销"]
    # “住宿费”已出现在原问题中跳过，“费用报销”不重复且未超上限
    assert terms == ["酒店", "报账", "费用报销"]

    terms, matched = expand_synonyms("住宿费报销", {"住宿": ["酒店"]}, limit=1)
    assert terms == ["酒店"]
    assert matched == ["住宿"]

    terms, matched = expand_synonyms("住宿费报销", {"住宿": ["酒店"]}, limit=0)
    assert terms == []
    assert matched == []


def test_rewrite_cache_expires():
    now = [0.0]
    cache = RewriteCache(ttl_s=10, clock=lambda: now[0])
    from agenthub_ai.rag.retrieve.rewrite import RewriteResult

    cache.set("k", RewriteResult(query="改写", method="llm"))
    assert cache.get("k") is not None
    now[0] = 11.0
    assert cache.get("k") is None
