"""Qdrant 轻量 REST 客户端（docs/05 §8.1）。

只依赖 httpx，不引入官方 SDK；覆盖建集合、批量 upsert、按过滤检索、
按文档删除与别名原子切换五个能力，足以支撑入库与召回。
"""

from __future__ import annotations

import logging
import uuid
from typing import Any, Sequence

import httpx

from agenthub_ai.settings import QdrantSettings

logger = logging.getLogger(__name__)

ALIAS_SUFFIX = "_active"
NAMESPACE = uuid.NAMESPACE_URL


class QdrantError(Exception):
    """Qdrant 调用失败。"""


def collection_name(kb_id: str, index_version: int) -> str:
    return f"kb_{kb_id}_v{index_version}"


def alias_name(kb_id: str) -> str:
    return f"kb_{kb_id}{ALIAS_SUFFIX}"


def point_id(chunk_id: str, index_version: int) -> str:
    return str(uuid.uuid5(NAMESPACE, f"{chunk_id}:{index_version}"))


class QdrantClient:
    def __init__(self, cfg: QdrantSettings, client: httpx.AsyncClient | None = None) -> None:
        self._cfg = cfg
        self._client = client
        self._owns_client = client is None

    @property
    def enabled(self) -> bool:
        return self._cfg.enabled

    def _http(self) -> httpx.AsyncClient:
        if self._client is None:
            headers = {"api-key": self._cfg.api_key} if self._cfg.api_key else {}
            self._client = httpx.AsyncClient(
                base_url=self._cfg.url.rstrip("/"),
                timeout=self._cfg.timeout_s,
                headers=headers,
            )
        return self._client

    async def aclose(self) -> None:
        if self._client is not None and self._owns_client:
            await self._client.aclose()
            self._client = None

    async def _request(
        self,
        method: str,
        path: str,
        *,
        json: dict[str, Any] | None = None,
        allow_404: bool = False,
    ) -> dict[str, Any] | None:
        if not self._cfg.enabled:
            raise QdrantError("Qdrant 未启用")
        try:
            response = await self._http().request(method, path, json=json)
        except httpx.HTTPError as exc:
            raise QdrantError(f"Qdrant 请求失败: {exc}") from exc
        if response.status_code == 404 and allow_404:
            return None
        if response.status_code >= 400:
            raise QdrantError(f"Qdrant 返回 {response.status_code}: {response.text[:200]}")
        if not response.content:
            return {}
        try:
            body = response.json()
        except ValueError as exc:
            raise QdrantError("Qdrant 返回不是合法 JSON") from exc
        return body if isinstance(body, dict) else {}

    async def collection_exists(self, name: str) -> bool:
        result = await self._request("GET", f"/collections/{name}", allow_404=True)
        return result is not None

    async def ensure_collection(self, name: str, size: int) -> None:
        if await self.collection_exists(name):
            return
        await self._request(
            "PUT",
            f"/collections/{name}",
            json={"vectors": {"size": size, "distance": self._cfg.distance}},
        )
        logger.info("qdrant_collection_created", extra={"event": "qdrant_collection", "collection": name})

    async def upsert(self, name: str, points: Sequence[dict[str, Any]]) -> int:
        written = 0
        batch_size = self._cfg.upsert_batch
        for start in range(0, len(points), batch_size):
            batch = list(points[start : start + batch_size])
            await self._request(
                "PUT",
                f"/collections/{name}/points?wait=true",
                json={"points": batch},
            )
            written += len(batch)
        return written

    async def delete_by_doc(self, name: str, kb_id: str, doc_id: str, index_version: int) -> None:
        await self._request(
            "POST",
            f"/collections/{name}/points/delete?wait=true",
            json={"filter": {"must": _scope_filter([kb_id], doc_id, index_version)}},
        )

    async def search(
        self,
        name: str,
        vector: Sequence[float],
        *,
        kb_id: str,
        limit: int,
        with_vector: bool = False,
    ) -> list[dict[str, Any]]:
        payload: dict[str, Any] = {
            "vector": list(vector),
            "limit": limit,
            "with_payload": True,
            "filter": {"must": _scope_filter([kb_id], None, None)},
        }
        # 多向量晚期交互近似需要取回切片向量做 MaxSim（docs/04 §7.19）
        if with_vector:
            payload["with_vector"] = True
        body = await self._request(
            "POST",
            f"/collections/{name}/points/search",
            json=payload,
        )
        result = (body or {}).get("result")
        return [item for item in result if isinstance(item, dict)] if isinstance(result, list) else []

    async def count(self, name: str) -> int:
        body = await self._request("POST", f"/collections/{name}/points/count", json={"exact": True})
        result = (body or {}).get("result")
        if isinstance(result, dict) and isinstance(result.get("count"), int):
            return result["count"]
        return 0

    async def point_alias(self, kb_id: str, target_collection: str) -> None:
        """把 kb_{kb_id}_active 原子切到目标集合；不存在时创建。"""

        alias = alias_name(kb_id)
        aliases = await self._list_aliases()
        actions: list[dict[str, Any]] = []
        if alias in aliases:
            if aliases[alias] == target_collection:
                return
            actions.append({"delete_alias": {"alias_name": alias}})
        actions.append({"create_alias": {"collection_name": target_collection, "alias_name": alias}})
        await self._request("POST", "/collections/aliases", json={"actions": actions})
        logger.info(
            "qdrant_alias_switched",
            extra={"event": "qdrant_alias", "alias": alias, "collection": target_collection},
        )

    async def _list_aliases(self) -> dict[str, str]:
        body = await self._request("GET", "/aliases")
        result = (body or {}).get("result")
        aliases = result.get("aliases") if isinstance(result, dict) else None
        if not isinstance(aliases, list):
            return {}
        return {
            str(item["alias_name"]): str(item["collection_name"])
            for item in aliases
            if isinstance(item, dict) and item.get("alias_name") and item.get("collection_name")
        }


def _scope_filter(
    kb_ids: Sequence[str],
    doc_id: str | None,
    index_version: int | None,
) -> list[dict[str, Any]]:
    must: list[dict[str, Any]] = [
        {"key": "kb_id", "match": {"any": list(kb_ids)}},
        {"key": "enabled", "match": {"value": True}},
    ]
    if doc_id:
        must.append({"key": "doc_id", "match": {"value": doc_id}})
    if index_version is not None:
        must.append({"key": "index_version", "match": {"value": index_version}})
    return must
