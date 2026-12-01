"""查询分解与多路召回：规则拆分、路数上限、跨路融合与候选裁剪（docs/04 §7.13）。"""

from __future__ import annotations

from dataclasses import dataclass
from types import SimpleNamespace

import pytest

from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.retrieve.decompose import decompose_query, parse_llm_queries, rule_decompose
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve

COMPLEX_QUERY = "出差住宿标准是多少？发票什么时候提交？"


class FakeDatabase:
    def __init__(self) -> None:
        self.contents = {
            "c1": {"chunk_id": "c1", "doc_id": "d1", "content": "员工出差住宿标准为每晚五百元", "page_start": 3,
                   "parent_id": "p1", "level": 1, "heading_path": "第二章/住宿"},
            "c2": {"chunk_id": "c2", "doc_id": "d2", "content": "发票需在行程结束后提交", "page_start": 1,
                   "parent_id": "p2", "level": 1, "heading_path": "第一章/报销"},
            "c3": {"chunk_id": "c3", "doc_id": "d3", "content": "住宿费用超标准需审批", "page_start": 2,
                   "parent_id": "p3", "level": 1, "heading_path": "第二章/审批"},
            "c4": {"chunk_id": "c4", "doc_id": "d4", "content": "交通补贴按城市等级发放", "page_start": 4,
                   "parent_id": "p4", "level": 1, "heading_path": "第三章/交通"},
        }
        self.parents = {
            "p1": {"chunk_id": "p1", "content": "员工出差住宿标准为每晚五百元，超标准部分需自理。",
                   "heading_path": "第二章/住宿", "page_start": 3},
            "p2": {"chunk_id": "p2", "content": "发票需在行程结束后十个工作日内提交，逾期不予报销。",
                   "heading_path": "第一章/报销", "page_start": 1},
            "p3": {"chunk_id": "p3", "content": "住宿费用超标准需提前审批。", "heading_path": "第二章/审批", "page_start": 2},
            "p4": {"chunk_id": "p4", "content": "交通补贴按城市等级发放。", "heading_path": "第三章/交通", "page_start": 4},
        }
        self.titles = {"d1": "员工手册", "d2": "报销制度", "d3": "审批规范", "d4": "差旅细则"}

    async def query(self, sql: str, params=()):
        if "FROM chunk_meta" in sql:
            if "level = 0" in sql:
                return [self.parents[item] for item in params if item in self.parents]
            return [self.contents[item] for item in params if item in self.contents]
        if "FROM document" in sql:
            return [{"id": doc_id, "name": title} for doc_id, title in self.titles.items() if doc_id in params]
        return []


class RecordingEmbedder:
    """记录每次嵌入的批次，向量首维编码路序号，便于假 Qdrant 返回不同结果。"""

    def __init__(self) -> None:
        self.ready = True
        self.rerank_ready = True
        self.batches: list[list[str]] = []
        self.rerank_sizes: list[int] = []

    async def embed(self, texts):
        self.batches.append(list(texts))
        return [[float(index + 1), 0.0, 0.0] for index in range(len(texts))]

    async def rerank(self, query, documents, top_n):
        self.rerank_sizes.append(len(documents))
        return [(index, round(0.9 - index * 0.1, 2)) for index in range(len(documents))]


class RouteQdrant:
    """按路序号返回不同命中；第二路与第一路共享 c2，用于验证跨路去重。"""

    enabled = True

    async def search(self, name, vector, *, kb_id, limit):
        route = int(vector[0]) - 1
        rows = {
            0: [("c1", 0.90), ("c2", 0.80)],
            1: [("c2", 0.95), ("c3", 0.70)],
        }.get(route, [("c4", 0.60)])
        return [
            {"id": f"p{chunk_id}", "score": score, "payload": {"chunk_id": chunk_id, "doc_id": f"d{chunk_id[1:]}"}}
            for chunk_id, score in rows
        ][:limit]


class QueryBm25:
    def active_version(self, kb_id):
        return 3

    def has_shards(self, kb_id, version):
        return True

    def search(self, kb_id, query, top_k):
        if "住宿" in query:
            return [Bm25Hit("c1", "d1", 1.0)]
        if "发票" in query:
            return [Bm25Hit("c2", "d2", 1.2)]
        return []


class FakeLLM:
    def __init__(self, *, available: bool = True, text: str = "", error: Exception | None = None) -> None:
        self.available = available
        self._text = text
        self._error = error
        self.calls = 0

    async def complete_chat(self, messages, **kwargs):
        self.calls += 1
        if self._error is not None:
            raise self._error
        return SimpleNamespace(text=self._text)


def _options(**overrides) -> RetrievalOptions:
    base = {
        "decompose_enabled": True,
        "decompose_max_queries": 3,
        "decompose_min_chars": 12,
        "decompose_min_sub_chars": 4,
        "candidate_pool": 3,
        "rerank_candidates": 2,
    }
    base.update(overrides)
    return RetrievalOptions(**base)


def test_rule_decompose_splits_multi_intent_query():
    assert rule_decompose(COMPLEX_QUERY) == ["出差住宿标准是多少", "发票什么时候提交"]


def test_rule_decompose_keeps_simple_query():
    assert rule_decompose("住宿标准是多少") == []


def test_rule_decompose_skips_unsafe_short_pieces():
    # 「和」切出的「上海」过短，整体保留原句，避免丢失限定条件
    assert rule_decompose("上海和北京的气候差异") == []


def test_rule_decompose_caps_routes_and_merges_extra():
    queries = rule_decompose("甲甲甲甲？乙乙乙乙？丙丙丙丙？", max_queries=2)

    assert len(queries) == 2
    assert queries[0] == "甲甲甲甲"
    assert "乙乙乙乙" in queries[1] and "丙丙丙丙" in queries[1]


def test_parse_llm_queries_tolerates_code_fence():
    text = '```json\n{"queries":["住宿标准","发票提交时间","住宿标准"]}\n```'

    assert parse_llm_queries(text, max_queries=3) == ["住宿标准", "发票提交时间"]


async def test_decompose_disabled_keeps_single_route():
    result = await decompose_query(COMPLEX_QUERY, enabled=False)

    assert result.queries == [COMPLEX_QUERY]
    assert result.method == "none"


async def test_decompose_llm_failure_falls_back_to_rules():
    llm = FakeLLM(error=RuntimeError("timeout"))

    result = await decompose_query(
        COMPLEX_QUERY,
        min_chars=12,
        llm_enabled=True,
        llm=llm,
    )

    assert llm.calls == 1
    assert result.method == "rule"
    assert result.queries == ["出差住宿标准是多少", "发票什么时候提交"]
    assert result.degraded == "decompose_failed"


async def test_decompose_llm_output_used_when_valid():
    llm = FakeLLM(text='{"queries":["住宿标准与上限","发票提交时限"]}')

    result = await decompose_query(
        COMPLEX_QUERY,
        min_chars=12,
        llm_enabled=True,
        llm=llm,
    )

    assert result.method == "llm"
    assert result.queries == ["住宿标准与上限", "发票提交时限"]
    assert result.degraded is None


async def test_retrieve_recalls_each_sub_query_and_fuses_without_duplicates():
    embedder = RecordingEmbedder()

    result = await retrieve(
        COMPLEX_QUERY,
        ["kb-1"],
        top_k=3,
        options=_options(),
        database=FakeDatabase(),
        embedder=embedder,
        qdrant=RouteQdrant(),
        bm25=QueryBm25(),
    )

    assert result.sub_queries == ["出差住宿标准是多少", "发票什么时候提交"]
    assert result.decompose_method == "rule"
    # 两个子查询合并成一次嵌入请求，避免逐路串行往返
    assert embedder.batches == [["出差住宿标准是多少", "发票什么时候提交"]]
    fused_ids = [hit.chunk_id for hit in result.fused]
    assert fused_ids == ["c2", "c1", "c3"]
    assert len(fused_ids) == len(set(fused_ids))
    # 候选池 3 条、重排候选 2 条：先裁剪再送重排
    assert embedder.rerank_sizes == [2]
    assert result.timings["decompose"] >= 0
    assert result.to_dict()["subQueries"] == result.sub_queries


async def test_retrieve_single_route_when_decompose_disabled():
    embedder = RecordingEmbedder()

    result = await retrieve(
        COMPLEX_QUERY,
        ["kb-1"],
        top_k=3,
        options=_options(decompose_enabled=False),
        database=FakeDatabase(),
        embedder=embedder,
        qdrant=RouteQdrant(),
        bm25=QueryBm25(),
    )

    assert result.sub_queries == [COMPLEX_QUERY]
    assert result.decompose_method == "none"
    assert embedder.batches == [[COMPLEX_QUERY]]


async def test_retrieve_caps_candidate_pool_before_rerank():
    embedder = RecordingEmbedder()

    result = await retrieve(
        COMPLEX_QUERY,
        ["kb-1"],
        top_k=5,
        options=_options(candidate_pool=1, rerank_candidates=5),
        database=FakeDatabase(),
        embedder=embedder,
        qdrant=RouteQdrant(),
        bm25=QueryBm25(),
    )

    assert len(result.fused) == 1
    assert embedder.rerank_sizes == [1]
    assert len(result.reranked) <= 1


async def test_retrieve_reports_decompose_fallback_in_degraded():
    result = await retrieve(
        COMPLEX_QUERY,
        ["kb-1"],
        top_k=3,
        options=_options(decompose_llm_enabled=True),
        database=FakeDatabase(),
        embedder=RecordingEmbedder(),
        qdrant=RouteQdrant(),
        bm25=QueryBm25(),
        llm=FakeLLM(error=RuntimeError("boom")),
    )

    assert result.decompose_method == "rule"
    assert "decompose_failed" in result.degraded


@dataclass
class FakeResult:
    def to_dict(self) -> dict:
        return {"rewritten": "q", "subQueries": ["q"], "decomposeMethod": "none", "dense": [], "sparse": [],
                "fused": [], "reranked": [], "timings": {}, "degraded": []}


def test_debug_api_accepts_decompose_toggle(client, auth_headers, monkeypatch):
    captured = {}

    async def fake_retrieve(*args, **kwargs):
        captured["options"] = kwargs["options"]
        return FakeResult()

    monkeypatch.setattr("agenthub_ai.api.rag.retrieve", fake_retrieve)

    response = client.post(
        "/internal/v1/retrieval/debug",
        json={"kbIds": ["kb-1"], "query": COMPLEX_QUERY, "topK": 5, "options": {"decompose": False}},
        headers=auth_headers,
    )

    assert response.json()["code"] == 0
    assert captured["options"].decompose_enabled is False


def test_debug_api_defaults_to_settings_decompose(client, auth_headers, monkeypatch):
    captured = {}

    async def fake_retrieve(*args, **kwargs):
        captured["options"] = kwargs["options"]
        return FakeResult()

    monkeypatch.setattr("agenthub_ai.api.rag.retrieve", fake_retrieve)

    response = client.post(
        "/internal/v1/retrieval/debug",
        json={"kbIds": ["kb-1"], "query": COMPLEX_QUERY, "topK": 5},
        headers=auth_headers,
    )

    assert response.json()["code"] == 0
    assert captured["options"].decompose_enabled is True
    assert pytest.approx(captured["options"].decompose_timeout_s) == 3.0
