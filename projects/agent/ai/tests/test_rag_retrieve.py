"""检索编排：RRF 融合、降级标记与重排过滤。"""

from __future__ import annotations

import asyncio
import threading

import pytest

from agenthub_ai.rag.bm25_index import Bm25Hit
from agenthub_ai.rag.retrieve.service import Hit, RetrievalOptions, fuse, retrieve


class FakeDatabase:
    def __init__(self) -> None:
        self.contents = {
            "c1": {"chunk_id": "c1", "doc_id": "d1", "content": "员工出差住宿标准为每晚五百元", "page_start": 3,
                   "parent_id": "p1", "level": 1, "heading_path": "第二章/住宿"},
            "c2": {"chunk_id": "c2", "doc_id": "d2", "content": "发票需在行程结束后提交", "page_start": 1,
                   "parent_id": "p2", "level": 1, "heading_path": "第一章/报销"},
            "c3": {"chunk_id": "c3", "doc_id": "d3", "content": "住宿费用超标准需审批", "page_start": None,
                   "parent_id": "p3", "level": 1, "heading_path": ""},
        }
        self.parents = {
            "p1": {"chunk_id": "p1", "content": "员工出差住宿标准为每晚五百元，超标准部分需自理。",
                   "heading_path": "第二章/住宿", "page_start": 3},
            "p2": {"chunk_id": "p2", "content": "发票需在行程结束后十个工作日内提交，逾期不予报销。",
                   "heading_path": "第一章/报销", "page_start": 1},
            "p3": {"chunk_id": "p3", "content": "住宿费用超标准需提前审批。", "heading_path": "", "page_start": None},
        }
        self.titles = {"d1": "员工手册", "d2": "报销制度", "d3": "审批规范"}

    async def query(self, sql: str, params=()):
        if "FROM chunk_meta" in sql:
            if "level = 0" in sql:
                return [self.parents[item] for item in params if item in self.parents]
            return [self.contents[item] for item in params if item in self.contents]
        if "FROM document" in sql:
            return [{"id": doc_id, "name": title} for doc_id, title in self.titles.items() if doc_id in params]
        return []


class FakeEmbedder:
    def __init__(self, ready: bool = True) -> None:
        self.ready = ready
        self.rerank_ready = ready
        self.rerank_sizes: list[int] = []

    async def embed(self, texts):
        return [[1.0, 0.0, 0.0] for _ in texts]

    async def rerank(self, query, documents, top_n):
        self.rerank_sizes.append(len(documents))
        return [(index, round(0.9 - index * 0.1, 2)) for index in range(len(documents))]


class FakeQdrant:
    enabled = True

    async def search(self, name, vector, *, kb_id, limit):
        return [
            {"id": "p1", "score": 0.82, "payload": {"chunk_id": "c1", "doc_id": "d1"}},
            {"id": "p2", "score": 0.61, "payload": {"chunk_id": "c2", "doc_id": "d2"}},
        ]


class WideQdrant:
    """返回 8 条稠密命中，用于验证重排候选裁剪。"""

    enabled = True

    async def search(self, name, vector, *, kb_id, limit):
        return [
            {"id": f"p{index}", "score": 1.0 - index * 0.05,
             "payload": {"chunk_id": f"c{index}", "doc_id": f"d{index}"}}
            for index in range(1, 9)
        ]


class FakeBm25:
    def __init__(self, empty: bool = False) -> None:
        self.empty = empty

    def active_version(self, kb_id):
        return None if self.empty else 3

    def has_shards(self, kb_id, version):
        return not self.empty

    def search(self, kb_id, query, top_k):
        if self.empty:
            return []
        return [Bm25Hit("c2", "d2", 1.2), Bm25Hit("c3", "d3", 0.8)]


def test_fuse_prefers_hits_from_both_channels():
    dense = [Hit("c1", "d1", 0.9), Hit("c2", "d2", 0.8)]
    sparse = [Hit("c2", "d2", 1.2), Hit("c3", "d3", 0.8)]

    fused = fuse(dense, sparse, rrf_k=60)

    assert [hit.chunk_id for hit in fused] == ["c2", "c1", "c3"]
    assert fused[0].dense_rank == 2
    assert fused[0].sparse_rank == 1


async def test_retrieve_merges_two_channels_and_reranks():
    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=3,
        options=RetrievalOptions(),
        database=FakeDatabase(),
        embedder=FakeEmbedder(),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(),
    )

    assert result.degraded == []
    assert [hit.chunk_id for hit in result.fused] == ["c2", "c1", "c3"]
    assert result.reranked[0].chunk_id == "c2"
    assert result.reranked[0].score == pytest.approx(0.9)
    assert result.reranked[0].title == "报销制度"
    assert result.reranked[0].snippet.startswith("发票")
    assert result.reranked[0].parent_id == "p2"
    assert result.reranked[0].context.startswith("发票需在行程结束后十个工作日")
    assert result.reranked[0].heading_path == "第一章/报销"
    assert result.timings["dense"] >= 0


async def test_retrieve_marks_degraded_when_channels_unavailable():
    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=5,
        options=RetrievalOptions(),
        database=FakeDatabase(),
        embedder=FakeEmbedder(ready=False),
        qdrant=FakeQdrant(),
        bm25=FakeBm25(empty=True),
    )

    assert "dense_failed" in result.degraded
    assert "bm25_missing" in result.degraded
    assert result.fused == []
    assert result.reranked == []


async def test_retrieve_runs_dense_and_sparse_concurrently():
    """稠密嵌入等待稀疏检索先返回，串行执行时该用例会失败（docs/03 §12.4）。"""

    sparse_done = threading.Event()

    class CoordinatedEmbedder(FakeEmbedder):
        async def embed(self, texts):
            assert await asyncio.to_thread(sparse_done.wait, 2.0), "稀疏检索未与稠密召回并发执行"
            return await super().embed(texts)

    class SignallingBm25(FakeBm25):
        def search(self, kb_id, query, top_k):
            rows = super().search(kb_id, query, top_k)
            sparse_done.set()
            return rows

    result = await asyncio.wait_for(
        retrieve(
            "住宿标准",
            ["kb-1"],
            top_k=3,
            options=RetrievalOptions(),
            database=FakeDatabase(),
            embedder=CoordinatedEmbedder(),
            qdrant=FakeQdrant(),
            bm25=SignallingBm25(),
        ),
        5,
    )

    assert "dense_failed" not in result.degraded
    assert [hit.chunk_id for hit in result.reranked]


async def test_retrieve_limits_rerank_candidates():
    embedder = FakeEmbedder()

    result = await retrieve(
        "住宿标准",
        ["kb-1"],
        top_k=5,
        options=RetrievalOptions(dense_top_k=10, sparse_top_k=10, rerank_candidates=3),
        database=FakeDatabase(),
        embedder=embedder,
        qdrant=WideQdrant(),
        bm25=FakeBm25(),
    )

    assert embedder.rerank_sizes == [3]
    assert len(result.fused) == 8
    assert len(result.reranked) <= 3
