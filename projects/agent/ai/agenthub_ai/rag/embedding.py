"""嵌入与重排客户端（docs/04 §6.6、§7.6）。

SiliconFlow 提供 OpenAI 兼容的 ``/embeddings`` 与 ``/rerank`` 接口：
- 嵌入：BAAI/bge-m3，1024 维，写入前做 L2 归一化；
- 重排：BAAI/bge-reranker-v2-m3，返回 0 到 1 的相关性分数。

任何失败都抛 ``EmbeddingError``，由调用方决定降级（入库置 failed、检索跳过该路）。
"""

from __future__ import annotations

import asyncio
import logging
import math
import time
from typing import Sequence

import httpx

from agenthub_ai.settings import EmbeddingSettings

logger = logging.getLogger(__name__)


class EmbeddingError(Exception):
    """嵌入或重排调用失败。"""


def _normalize(vector: Sequence[float]) -> list[float]:
    norm = math.sqrt(sum(float(value) * float(value) for value in vector))
    if norm == 0:
        return [0.0 for _ in vector]
    return [float(value) / norm for value in vector]


class SiliconFlowClient:
    """批量嵌入与重排；失败按 1s/2s/4s 退避重试。"""

    def __init__(self, cfg: EmbeddingSettings, client: httpx.AsyncClient | None = None) -> None:
        self._cfg = cfg
        self._client = client
        self._owns_client = client is None

    @property
    def ready(self) -> bool:
        return self._cfg.ready

    @property
    def rerank_ready(self) -> bool:
        return self._cfg.ready and self._cfg.rerank_enabled

    def _http(self) -> httpx.AsyncClient:
        if self._client is None:
            self._client = httpx.AsyncClient(
                base_url=self._cfg.base_url.rstrip("/"),
                timeout=self._cfg.timeout_s,
                headers={"Authorization": f"Bearer {self._cfg.api_key}"},
            )
        return self._client

    async def aclose(self) -> None:
        if self._client is not None and self._owns_client:
            await self._client.aclose()
            self._client = None

    async def embed(self, texts: Sequence[str]) -> list[list[float]]:
        """按 32 条一批、4 批并发向量化，返回与输入同序的 L2 归一化向量。"""

        if not texts:
            return []
        if not self.ready:
            raise EmbeddingError("嵌入服务未配置 API Key")
        semaphore = asyncio.Semaphore(self._cfg.concurrency)
        batches = [
            list(range(start, min(start + self._cfg.batch_size, len(texts))))
            for start in range(0, len(texts), self._cfg.batch_size)
        ]

        async def run(indexes: list[int]) -> list[tuple[int, list[float]]]:
            async with semaphore:
                payload = {
                    "model": self._cfg.model,
                    "input": [texts[index] for index in indexes],
                    "encoding_format": "float",
                }
                data = await self._post("/embeddings", payload, self._cfg.timeout_s)
                items = data.get("data")
                if not isinstance(items, list) or len(items) != len(indexes):
                    raise EmbeddingError("嵌入接口返回条数与请求不一致")
                ordered: list[tuple[int, list[float]]] = []
                for position, item in enumerate(items):
                    if not isinstance(item, dict) or "embedding" not in item:
                        raise EmbeddingError("嵌入接口返回结构不合法")
                    vector = item["embedding"]
                    if len(vector) != self._cfg.dimensions:
                        raise EmbeddingError(
                            f"嵌入维度不一致: 期望 {self._cfg.dimensions}，实际 {len(vector)}"
                        )
                    source = indexes[item.get("index", position)]
                    ordered.append((source, _normalize(vector)))
                return ordered

        async def guarded(indexes: list[int]) -> list[tuple[int, list[float]]]:
            try:
                return await run(indexes)
            except EmbeddingError:
                raise
            except Exception as exc:  # noqa: BLE001 - 统一转为嵌入错误，便于上层降级
                raise EmbeddingError(f"嵌入调用失败: {exc}") from exc

        results = await asyncio.gather(*(guarded(batch) for batch in batches))
        vectors: list[list[float] | None] = [None] * len(texts)
        for batch in results:
            for position, vector in batch:
                vectors[position] = vector
        if any(vector is None for vector in vectors):
            raise EmbeddingError("嵌入结果缺失")
        return [vector for vector in vectors if vector is not None]

    async def rerank(
        self,
        query: str,
        documents: Sequence[str],
        top_n: int,
    ) -> list[tuple[int, float]]:
        """返回 (原始下标, 相关性分数) 列表，按分数降序。"""

        if not documents:
            return []
        if not self.rerank_ready:
            raise EmbeddingError("重排服务未配置")
        payload = {
            "model": self._cfg.rerank_model,
            "query": query,
            "documents": [document[:2000] for document in documents],
            "top_n": max(1, min(top_n, len(documents))),
        }
        data = await self._post("/rerank", payload, self._cfg.rerank_timeout_s)
        items = data.get("results")
        if not isinstance(items, list):
            raise EmbeddingError("重排接口返回结构不合法")
        ranked: list[tuple[int, float]] = []
        for item in items:
            if not isinstance(item, dict):
                continue
            index = item.get("index")
            score = item.get("relevance_score")
            if isinstance(index, int) and isinstance(score, (int, float)):
                ranked.append((index, float(score)))
        ranked.sort(key=lambda pair: pair[1], reverse=True)
        return ranked

    async def _post(self, path: str, payload: dict[str, object], timeout_s: float) -> dict[str, object]:
        last_error: Exception | None = None
        for attempt in range(self._cfg.max_retries + 1):
            started = time.perf_counter()
            try:
                response = await self._http().post(path, json=payload, timeout=timeout_s)
                if response.status_code >= 500:
                    raise EmbeddingError(f"上游返回 {response.status_code}")
                if response.status_code >= 400:
                    raise EmbeddingError(
                        f"上游返回 {response.status_code}: {response.text[:200]}"
                    )
                body = response.json()
                if not isinstance(body, dict):
                    raise EmbeddingError("上游返回不是 JSON 对象")
                logger.info(
                    "embedding_call",
                    extra={
                        "event": "embedding_call",
                        "path": path,
                        "attempt": attempt + 1,
                        "durationMs": int((time.perf_counter() - started) * 1000),
                    },
                )
                return body
            except EmbeddingError as exc:
                last_error = exc
                if "401" in str(exc) or "403" in str(exc):
                    break
            except (httpx.HTTPError, ValueError) as exc:
                last_error = exc
            if attempt < self._cfg.max_retries:
                await asyncio.sleep(2 ** attempt)
        raise EmbeddingError(f"调用 {path} 失败: {last_error}")
