"""SiliconFlow 嵌入与重排客户端：分批、归一化、重试与降级。"""

from __future__ import annotations

import json

import httpx
import pytest

from agenthub_ai.rag.embedding import EmbeddingError, SiliconFlowClient
from agenthub_ai.settings import EmbeddingSettings


def _cfg(**overrides) -> EmbeddingSettings:
    values = {
        "api_key": "test-key",
        "dimensions": 3,
        "batch_size": 2,
        "concurrency": 2,
        "max_retries": 0,
        "timeout_s": 5,
    }
    values.update(overrides)
    return EmbeddingSettings(**values)


def _client(handler, cfg: EmbeddingSettings) -> SiliconFlowClient:
    http = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="https://example.test/v1")
    return SiliconFlowClient(cfg, client=http)


async def test_embed_batches_and_normalizes():
    calls: list[list[str]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        calls.append(list(body["input"]))
        data = [
            {"index": index, "embedding": [float(len(text)), 0.0, 1.0]}
            for index, text in enumerate(body["input"])
        ]
        return httpx.Response(200, json={"data": data})

    client = _client(handler, _cfg())
    vectors = await client.embed(["a", "bb", "ccc", "dddd", "eeeee"])

    assert len(vectors) == 5
    assert sorted(len(batch) for batch in calls) == [1, 2, 2]
    assert all(abs(sum(value * value for value in vector) - 1.0) < 1e-9 for vector in vectors)
    assert vectors[0][0] == pytest.approx(1 / 2**0.5)
    await client.aclose()


async def test_embed_rejects_dimension_mismatch():
    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"data": [{"index": 0, "embedding": [1.0, 0.0]}]})

    client = _client(handler, _cfg(dimensions=3))
    with pytest.raises(EmbeddingError, match="维度"):
        await client.embed(["hello"])
    await client.aclose()


async def test_rerank_orders_by_score():
    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        assert body["model"] == "BAAI/bge-reranker-v2-m3"
        return httpx.Response(
            200,
            json={"results": [{"index": 2, "relevance_score": 0.2}, {"index": 0, "relevance_score": 0.9}]},
        )

    client = _client(handler, _cfg())
    ranked = await client.rerank("住宿标准", ["甲", "乙", "丙"], 3)

    assert ranked == [(0, 0.9), (2, 0.2)]
    await client.aclose()


async def test_retries_on_server_error(monkeypatch):
    attempts = {"count": 0}

    async def no_sleep(_: float) -> None:
        return None

    def handler(_: httpx.Request) -> httpx.Response:
        attempts["count"] += 1
        if attempts["count"] == 1:
            return httpx.Response(503, text="busy")
        return httpx.Response(200, json={"data": [{"index": 0, "embedding": [1.0, 0.0, 0.0]}]})

    monkeypatch.setattr("agenthub_ai.rag.embedding.asyncio.sleep", no_sleep)
    client = _client(handler, _cfg(max_retries=1))

    vectors = await client.embed(["hello"])

    assert attempts["count"] == 2
    assert vectors == [[1.0, 0.0, 0.0]]
    await client.aclose()


async def test_missing_api_key_is_rejected():
    client = SiliconFlowClient(_cfg(api_key=""))
    assert client.ready is False
    with pytest.raises(EmbeddingError, match="API Key"):
        await client.embed(["hello"])
