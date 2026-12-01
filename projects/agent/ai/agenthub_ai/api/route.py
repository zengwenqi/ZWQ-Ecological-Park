"""意图路由入口：POST /internal/v1/route（docs/05 §13.1）。"""

from __future__ import annotations

import logging
import time
from typing import Any

from fastapi import APIRouter, Depends

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.schemas import RouteRequest, RouteResult
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.llm.deepseek import DeepSeekClient
from agenthub_ai.routing.cache import (
    build_cache_key,
    get_redis_cache,
    get_route_cache,
    is_cacheable,
)
from agenthub_ai.routing.classifier import ClassificationError, classify
from agenthub_ai.routing.labels import normalize_intent, route_for_intent
from agenthub_ai.settings import get_settings

router = APIRouter(prefix="/internal/v1", tags=["internal"])
logger = logging.getLogger(__name__)

_client: DeepSeekClient | None = None


def get_llm_client() -> DeepSeekClient:
    """复用同一个客户端，避免每次请求重建连接池配置。"""

    global _client
    if _client is None:
        _client = DeepSeekClient(get_settings())
    return _client


def reset_llm_client() -> None:
    global _client
    _client = None


def _elapsed_ms(started: float) -> int:
    return int((time.perf_counter() - started) * 1000)


def _respond(result: RouteResult, payload: RouteRequest, started: float) -> dict[str, Any]:
    final = result.model_copy(update={"latencyMs": _elapsed_ms(started)})
    logger.info(
        "route_decision",
        extra={
            "event": "route_decision",
            "route": final.route,
            "intent": final.intent,
            "confidence": final.confidence,
            "reason": final.reason,
            "cacheHit": final.cacheHit,
            "latencyMs": final.latencyMs,
            "questionLength": len(payload.question),
            "allowedToolCount": payload.allowedToolCount,
        },
    )
    return build_envelope(data=final.model_dump())


@router.post("/route", dependencies=[Depends(require_internal_token)])
async def route_intent(payload: RouteRequest) -> dict[str, Any]:
    settings = get_settings()
    started = time.perf_counter()

    # 1. 显式选库直接走深度路径，不消耗模型额度
    if payload.hasKbSelection:
        return _respond(
            RouteResult(
                route="deep",
                intent="knowledge_qa",
                confidence=1.0,
                reason="selected_kb",
                latencyMs=0,
            ),
            payload,
            started,
        )

    # 2. 进程内 LRU（L1）→ Redis（L2）
    cache = get_route_cache()
    redis_cache = get_redis_cache()
    cacheable = is_cacheable(payload.question)
    cache_key = build_cache_key(payload.question, payload.hasKbSelection, payload.allowedToolCount)
    if cacheable:
        cached = cache.get(cache_key)
        if cached is not None:
            return _respond(cached.model_copy(update={"cacheHit": True}), payload, started)
        if redis_cache is not None:
            cached = await redis_cache.get(cache_key)
            if cached is not None:
                # 回填 L1，后续请求不再访问 Redis
                cache.set(cache_key, cached)
                return _respond(cached.model_copy(update={"cacheHit": True}), payload, started)

    # 3. 模型分类；任何失败都按契约降级为快路径
    try:
        classification = await classify(payload, client=get_llm_client(), settings=settings)
    except ClassificationError as exc:
        logger.warning("route_classify_failed: %s", exc, extra={"event": "route_classify_failed"})
        return _respond(
            RouteResult(
                route="fast",
                intent="general_qa",
                confidence=0.0,
                reason="degraded",
                latencyMs=0,
            ),
            payload,
            started,
        )

    # 4. 阈值判定：工具数为 0 不允许判 tool_task，低置信一律快路径
    intent = normalize_intent(classification.label, payload.allowedToolCount)
    if intent is None:
        result = RouteResult(
            route="fast",
            intent="general_qa",
            confidence=classification.confidence,
            reason="rule_fallback",
            latencyMs=0,
        )
    elif classification.confidence < settings.routing.confidence_threshold:
        result = RouteResult(
            route="fast",
            intent=intent,
            confidence=classification.confidence,
            reason="rule_fallback",
            latencyMs=0,
        )
    else:
        result = RouteResult(
            route=route_for_intent(intent),
            intent=intent,
            confidence=classification.confidence,
            reason="classifier",
            latencyMs=0,
        )

    # 5. 只缓存模型给出的结果，降级结果不缓存，避免污染
    if cacheable:
        cache.set(cache_key, result)
        if redis_cache is not None:
            await redis_cache.set(cache_key, result)
    return _respond(result, payload, started)
