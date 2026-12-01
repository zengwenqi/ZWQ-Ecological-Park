"""记忆内部接口：摘要、抽取、删除与清空（docs/05 §13.5 I-08~I-11）。"""

from __future__ import annotations

import logging
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query, Response

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.route import get_llm_client
from agenthub_ai.api.schemas import (
    MemoryExtractRequest,
    MemoryExtractResult,
    MemorySummaryRequest,
    MemorySummaryResult,
)
from agenthub_ai.infra.db import get_database
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.memory.service import clear_items, delete_item, run_extraction, run_summary
from agenthub_ai.memory.store import MemoryStore, MySqlMemoryStore
from agenthub_ai.settings import get_settings

router = APIRouter(prefix="/internal/v1/memory", tags=["internal"])
logger = logging.getLogger(__name__)


def get_memory_store() -> MemoryStore:
    """每次请求构造轻量对象，底层连接按操作创建。"""

    return MySqlMemoryStore(get_database())


@router.post(
    "/summary",
    dependencies=[Depends(require_internal_token)],
)
async def memory_summary(payload: MemorySummaryRequest) -> dict[str, Any]:
    result: MemorySummaryResult = await run_summary(
        payload,
        store=get_memory_store(),
        client=get_llm_client(),
        settings=get_settings(),
    )
    return build_envelope(data=result.model_dump())


@router.post(
    "/extract",
    dependencies=[Depends(require_internal_token)],
)
async def memory_extract(payload: MemoryExtractRequest) -> dict[str, Any]:
    result: MemoryExtractResult = await run_extraction(
        payload,
        store=get_memory_store(),
        client=get_llm_client(),
        settings=get_settings(),
    )
    return build_envelope(data=result.model_dump())


@router.delete("/items", dependencies=[Depends(require_internal_token)])
async def memory_clear(
    user_id: Annotated[str, Query(alias="userId", min_length=1, max_length=64)],
    mem_type: Annotated[str | None, Query(alias="type", max_length=12)] = None,
) -> dict[str, Any]:
    deleted = await clear_items(get_memory_store(), user_id=user_id, mem_type=mem_type)
    return build_envelope(data={"deleted": deleted})


@router.delete("/items/{memory_id}", dependencies=[Depends(require_internal_token)])
async def memory_delete(
    memory_id: str,
    user_id: Annotated[str, Query(alias="userId", min_length=1, max_length=64)],
) -> Response:
    await delete_item(get_memory_store(), user_id=user_id, memory_id=memory_id)
    return Response(status_code=204)
