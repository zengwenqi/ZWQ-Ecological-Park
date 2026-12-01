"""单轮对话编排：路由 → 图执行 → 事件收尾（docs/04 §3.3、§3.6）。"""

from __future__ import annotations

import asyncio
import logging
import time

from agenthub_ai.api.schemas import ChatStreamRequest
from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.runtime.clarify import plan_clarification
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.runtime.graph import run_deep_graph, run_fast_graph, run_team_graph
from agenthub_ai.runtime.mock import stream_stub
from agenthub_ai.runtime.nodes import RuntimeContext
from agenthub_ai.runtime.state import estimate_tokens, initial_state
from agenthub_ai.runtime.workspace_tools import (
    TOOL_DEFINITIONS as WORKSPACE_TOOL_DEFINITIONS,
    WORKSPACE_TOOL_NAMES,
)
from agenthub_ai.settings import ModelProfileSettings, Settings

logger = logging.getLogger(__name__)


def _now_ms() -> int:
    return int(time.time() * 1000)


def decide_route(request: ChatStreamRequest) -> tuple[str, str, float]:
    """Java 下发的 mode 优先；缺省时按选库情况做规则兜底（docs/04 §4.3）。"""

    if request.mode == "fast":
        return "fast", "manual", 1.0
    if request.mode == "deep":
        return "deep", "manual", 1.0
    if request.workspaceFolderId:
        # 绑定工作空间时走深度路径，才能启用文件工具与 ReAct 循环
        return "deep", "workspace_bound", 0.9
    if request.kbIds:
        return "deep", "selected_kb", 1.0
    return "fast", "rule_fallback", 0.5


def resolve_model(
    requested: str | None,
    settings: Settings,
) -> tuple[str, ModelProfileSettings | None, str]:
    """校验 Java 下发的模型名并返回其生成参数（docs/04 §3.10）。

    模型选择由 Java 控制面完成；Python 仅在开关开启时做白名单校验与参数覆盖，
    防止任意模型名进入上游，同时保持关闭时行为不变。
    """

    default = settings.default_model
    cfg = settings.model_routing
    model = (requested or "").strip() or default
    if not cfg.enabled:
        return model, None, "routing_disabled"
    if cfg.allowed_models and model not in cfg.allowed_models:
        logger.warning(
            "model_not_allowed",
            extra={"event": "model_not_allowed", "model": model, "fallback": default},
        )
        return default, cfg.profiles.get(default), "not_allowed"
    return model, cfg.profiles.get(model), "routed"


def _remaining_seconds(deadline_at_ms: int, stream_timeout_s: float) -> float | None:
    """本轮剩余执行预算；返回 None 表示不限时，任务只受 token 配额约束。"""

    limits: list[float] = []
    if deadline_at_ms and deadline_at_ms > 0:
        limits.append(deadline_at_ms / 1000 - time.time())
    if stream_timeout_s and stream_timeout_s > 0:
        limits.append(stream_timeout_s)
    if not limits:
        return None
    return min(limits)


def _partial_usage(
    ctx: RuntimeContext | None,
    request: ChatStreamRequest,
    current: dict[str, int],
) -> dict[str, int]:
    answer = "".join(ctx.answer_parts) if ctx is not None else ""
    return {
        "inputTokens": current.get("inputTokens") or estimate_tokens(request.content),
        "outputTokens": current.get("outputTokens") or (estimate_tokens(answer) if answer else 0),
        "cost": 0,
    }


def _attach_retrieval(ctx: RuntimeContext) -> None:
    """深度路径按需装配检索依赖；任一不可用由检索节点自行降级。"""

    try:
        from agenthub_ai.infra.db import get_database
        from agenthub_ai.rag.deps import get_bm25, get_embedder, get_qdrant

        ctx.database = get_database()
        ctx.embedder = get_embedder()
        ctx.qdrant = get_qdrant()
        ctx.bm25 = get_bm25()
    except Exception:
        logger.warning(
            "retrieval_deps_unavailable",
            extra={"event": "retrieval_deps_unavailable"},
            exc_info=True,
        )


async def _attach_tools(ctx: RuntimeContext, request: ChatStreamRequest) -> None:
    """装配 MCP 工具与工作空间内置文件工具；未启用时保持纯文本回答（docs/04 §9.5）。"""

    allowed = [str(item).strip().lower() for item in (request.allowedTools or []) if str(item).strip()]
    cfg = ctx.settings.mcp
    budget = max(0, min(int(request.budget.maxToolCalls or 0), cfg.max_calls_per_turn))
    workspace_enabled = bool(request.workspaceFolderId)
    if not allowed and not workspace_enabled:
        return
    if budget <= 0:
        logger.info(
            "tools_skipped",
            extra={"event": "tools_skipped", "requestId": request.requestId, "reason": "budget_zero"},
        )
        return

    ctx.max_tool_calls = budget
    # ReAct 深度化开启时用独立的推理轮次上限；关闭时沿用 mcp.max_steps
    ctx.max_steps = ctx.settings.react.max_steps if ctx.settings.react.enabled else cfg.max_steps
    ctx.allowed_tools = set(allowed)
    ctx.tool_definitions = []

    if workspace_enabled:
        ctx.workspace_folder_id = request.workspaceFolderId
        ctx.workspace_user_id = request.userId
        ctx.workspace_conversation_id = request.conversationId
        ctx.allowed_tools |= WORKSPACE_TOOL_NAMES
        ctx.tool_definitions.extend(WORKSPACE_TOOL_DEFINITIONS)

    if allowed and cfg.enabled:
        try:
            from agenthub_ai.mcp.registry import get_registry

            ctx.tool_registry = get_registry()
            ctx.tool_definitions.extend(await ctx.tool_registry.tool_definitions(allowed))
            ctx.tool_name_map = await ctx.tool_registry.tool_aliases(allowed)
        except Exception:
            logger.warning(
                "mcp_tools_unavailable",
                extra={"event": "mcp_tools_unavailable", "requestId": request.requestId},
                exc_info=True,
            )

    logger.info(
        "tools_ready",
        extra={
            "event": "tools_ready",
            "requestId": request.requestId,
            "allowedCount": len(allowed),
            "workspaceEnabled": workspace_enabled,
            "toolCount": len(ctx.tool_definitions or []),
            "maxToolCalls": budget,
            "maxSteps": ctx.max_steps,
            "reactEnabled": ctx.settings.react.enabled,
        },
    )


async def _stream_clarification(answer: str, sink: EventSink) -> None:
    """澄清问句按 token 分段流式输出；本轮不检索，因此不产生引用事件。"""

    for offset in range(0, len(answer), 200):
        await sink.emit("token", {"delta": answer[offset : offset + 200]})


async def run_turn(request: ChatStreamRequest, sink: EventSink, settings: Settings) -> None:
    started = time.perf_counter()
    started_at = _now_ms()
    route, reason, confidence = decide_route(request)
    # 自定义模型覆盖接口地址、密钥与模型名；缺省时回退全局配置，行为与原先一致
    client = DeepSeekClient(
        settings,
        base_url=request.baseUrl,
        api_key=request.apiKey,
        model=request.model,
    )
    if request.baseUrl:
        # 管理员配置的模型不在路由白名单内，直接按请求模型名执行
        model = (request.model or "").strip() or settings.default_model
        model_profile = None
        model_reason = "custom_endpoint"
    else:
        model, model_profile, model_reason = resolve_model(request.model, settings)
    # 快速与深度路径均走真实模型；未配置密钥时统一降级为本地占位
    use_llm = client.available
    ctx: RuntimeContext | None = None
    usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    finish_reason = "stop"

    logger.info(
        "turn_start",
        extra={
            "event": "turn_start",
            "requestId": request.requestId,
            "route": route,
            "reason": reason,
            "useLlm": use_llm,
            "model": model,
            "modelReason": model_reason,
            "multiAgent": route == "deep" and settings.multi_agent.enabled,
        },
    )

    try:
        await sink.emit(
            "start",
            {
                "requestId": request.requestId,
                "messageId": request.assistantMessageId,
                "conversationId": request.conversationId,
                "runId": None,
                "route": route,
                "mode": request.mode,
                "model": model,
                "startedAt": started_at,
            },
        )
        await sink.emit("route", {"route": route, "reason": reason, "confidence": confidence})

        # 对话式检索：仅深路径且已选知识库时判定是否先澄清（docs/04 §3.12）
        clarify = None
        if settings.clarify.enabled and route == "deep" and request.kbIds:
            clarify = await plan_clarification(
                request.content,
                [{"role": item.role, "content": item.content} for item in request.history],
                settings,
                client if (use_llm and settings.clarify.llm_enabled) else None,
            )
            logger.info(
                "clarify_decision",
                extra={
                    "event": "clarify_decision",
                    "requestId": request.requestId,
                    "needsClarification": clarify.needs_clarification,
                    "reason": clarify.reason,
                    "method": clarify.method,
                    "rounds": clarify.rounds,
                },
            )

        if clarify is not None and clarify.needs_clarification:
            # 本轮只追问不检索：输出澄清问句与选项，finishReason 保持 stop
            await _stream_clarification(clarify.answer, sink)
            usage = {
                "inputTokens": clarify.usage.get("inputTokens") or estimate_tokens(request.content),
                "outputTokens": clarify.usage.get("outputTokens") or estimate_tokens(clarify.answer),
                "cost": 0,
            }
        elif use_llm:
            ctx = RuntimeContext(
                sink=sink,
                client=client,
                settings=settings,
                model=model,
                deadline_at_ms=request.deadlineAt,
                max_tokens=model_profile.max_tokens if model_profile else None,
                temperature=model_profile.temperature if model_profile else None,
                supports_temperature=model_profile.supports_temperature if model_profile else True,
            )
            if route == "deep":
                _attach_retrieval(ctx)
                await _attach_tools(ctx, request)
            remaining = _remaining_seconds(request.deadlineAt, settings.stream_timeout_s)
            if remaining is not None and remaining <= 0:
                raise TimeoutError("deadline exceeded")
            state = initial_state(request, route=route, reason=reason, confidence=confidence)
            # 澄清回答经合并后替换原始问题，检索与生成统一使用有效查询
            if clarify is not None and clarify.question and clarify.question != request.content:
                state["question"] = clarify.question
            # 多智能体仅在深路径、且显式开启时接管；关闭时编译与执行路径保持原样
            use_team = route == "deep" and settings.multi_agent.enabled
            if use_team:
                runner = run_team_graph
            else:
                runner = run_deep_graph if route == "deep" else run_fast_graph
            if remaining is None:
                result = await runner(state, ctx)
            else:
                async with asyncio.timeout(remaining):
                    result = await runner(state, ctx)
            finish_reason = result.get("finish_reason") or "stop"
            usage = result.get("usage") or usage
        else:
            if route == "deep":
                logger.info(
                    "deep_path_pending",
                    extra={"event": "deep_path_pending", "requestId": request.requestId, "reason": reason},
                )
            else:
                logger.info(
                    "llm_unavailable_fallback",
                    extra={
                        "event": "llm_unavailable_fallback",
                        "requestId": request.requestId,
                        "apiKeyConfigured": client.available,
                    },
                )
            answer = await stream_stub(request, sink, settings, route=route, reason=reason)
            usage = {
                "inputTokens": estimate_tokens(request.content),
                "outputTokens": estimate_tokens(answer),
                "cost": 0,
            }

        await sink.emit("usage", usage)
        await sink.emit(
            "done",
            {
                "finishReason": finish_reason,
                "durationMs": int((time.perf_counter() - started) * 1000),
                "messageId": request.assistantMessageId,
                "inputTokens": usage["inputTokens"],
                "outputTokens": usage["outputTokens"],
            },
        )
        logger.info(
            "turn_finish",
            extra={
                "event": "turn_finish",
                "requestId": request.requestId,
                "route": route,
                "finishReason": finish_reason,
                "inputTokens": usage["inputTokens"],
                "outputTokens": usage["outputTokens"],
                "durationMs": int((time.perf_counter() - started) * 1000),
            },
        )
    except asyncio.CancelledError:
        logger.info(
            "turn_cancelled",
            extra={"event": "turn_cancelled", "requestId": request.requestId, "route": route},
        )
        raise
    except TimeoutError:
        usage = _partial_usage(ctx, request, usage)
        await sink.emit("usage", usage)
        await sink.emit("error", {"code": 90001, "message": "智能面响应超时", "retryable": True})
        await sink.emit(
            "done",
            {
                "finishReason": "timeout",
                "durationMs": int((time.perf_counter() - started) * 1000),
                "messageId": request.assistantMessageId,
                "inputTokens": usage["inputTokens"],
                "outputTokens": usage["outputTokens"],
            },
        )
        logger.warning(
            "turn_timeout",
            extra={"event": "turn_timeout", "requestId": request.requestId, "route": route},
        )
    except LLMError as exc:
        usage = _partial_usage(ctx, request, usage)
        await sink.emit("usage", usage)
        await sink.emit(
            "error",
            {"code": exc.code, "message": exc.message[:200], "retryable": exc.retryable},
        )
        await sink.emit(
            "done",
            {
                "finishReason": "error",
                "durationMs": int((time.perf_counter() - started) * 1000),
                "messageId": request.assistantMessageId,
                "inputTokens": usage["inputTokens"],
                "outputTokens": usage["outputTokens"],
            },
        )
        logger.warning(
            "turn_llm_failed",
            extra={
                "event": "turn_llm_failed",
                "requestId": request.requestId,
                "code": exc.code,
                "statusCode": exc.status,
            },
        )
    except Exception:
        logger.exception(
            "turn_failed",
            extra={"event": "turn_failed", "requestId": request.requestId},
        )
        usage = _partial_usage(ctx, request, usage)
        await sink.emit("usage", usage)
        await sink.emit("error", {"code": 20011, "message": "智能面执行失败", "retryable": True})
        await sink.emit(
            "done",
            {
                "finishReason": "error",
                "durationMs": int((time.perf_counter() - started) * 1000),
                "messageId": request.assistantMessageId,
                "inputTokens": usage["inputTokens"],
                "outputTokens": usage["outputTokens"],
            },
        )
    finally:
        await sink.close()
