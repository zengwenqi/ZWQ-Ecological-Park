"""Prompt 缓存失效：I-23（docs/05 §13.9）。"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends
from pydantic import BaseModel, ConfigDict, Field

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.prompts.cache import get_prompt_cache

router = APIRouter(
    prefix="/internal/v1/prompts",
    tags=["internal"],
    dependencies=[Depends(require_internal_token)],
)


class PromptCacheInvalidateRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    traceId: str | None = Field(default=None, max_length=64)
    # 为空表示清空全部 Prompt 缓存
    keys: list[str] = Field(default_factory=list, max_length=50)


@router.post("/cache/invalidate")
async def invalidate_prompt_cache(payload: PromptCacheInvalidateRequest) -> dict[str, Any]:
    invalidated = get_prompt_cache().invalidate(payload.keys)
    return build_envelope(data={"invalidated": invalidated})
