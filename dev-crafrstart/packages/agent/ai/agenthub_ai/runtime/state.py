"""Agent 运行时状态（docs/04 §3.2）。"""

from __future__ import annotations

from typing import Any, TypedDict

from agenthub_ai.api.schemas import ChatStreamRequest


class AgentState(TypedDict, total=False):
    """单轮状态；P1 只启用快速路径所需字段，深度路径字段在 M3/M4 补齐。"""

    # 标识
    trace_id: str
    request_id: str
    conversation_id: str
    user_id: str
    # 输入
    question: str
    mode: str
    kb_ids: list[str]
    memory_enabled: bool
    # 路由
    route: str
    route_reason: str
    route_confidence: float
    # 上下文
    system_prompt: str
    messages: list[dict[str, str]]
    memory_snippets: list[str]
    summary: str
    history: list[dict[str, str]]
    history_turns: int
    # 检索
    retrieved: list[dict[str, Any]]
    citations: list[dict[str, Any]]
    context_block: str
    retrieval_stats: dict[str, Any]
    # ReAct 工具循环（docs/04 §3.5）
    steps: int
    tool_steps: int
    pending_tool_calls: list[dict[str, Any]]
    tool_budget_exhausted: bool
    tool_results: list[dict[str, Any]]
    deep_prompt_ready: bool
    # 多智能体协作：规划出的子任务、并行执行结果与调度统计（docs/04 §3.11）
    subtasks: list[dict[str, Any]]
    subtask_results: list[dict[str, Any]]
    agent_stats: dict[str, Any]
    # 输出
    answer: str
    finish_reason: str
    usage: dict[str, Any]
    error: dict[str, Any] | None


def estimate_tokens(text: str) -> int:
    """粗略估算：中文按 1 字符 1 token，仅用于缺少服务端用量时的兜底。"""

    return max(1, len(text))


def initial_state(
    request: ChatStreamRequest,
    *,
    route: str,
    reason: str,
    confidence: float,
) -> AgentState:
    return AgentState(
        trace_id=request.traceId or "",
        request_id=request.requestId,
        conversation_id=request.conversationId,
        user_id=request.userId,
        question=request.content,
        mode=request.mode,
        kb_ids=list(request.kbIds),
        memory_enabled=request.memoryEnabled,
        route=route,
        route_reason=reason,
        route_confidence=confidence,
        messages=[],
        memory_snippets=list(request.memorySnippets) if request.memoryEnabled else [],
        summary=request.summary or "",
        history=[{"role": item.role, "content": item.content} for item in request.history],
        history_turns=request.budget.historyTurns,
        steps=0,
        tool_steps=0,
        pending_tool_calls=[],
        tool_budget_exhausted=False,
        tool_results=[],
        deep_prompt_ready=False,
        subtasks=[],
        subtask_results=[],
        agent_stats={},
        answer="",
        finish_reason="stop",
        usage={"inputTokens": 0, "outputTokens": 0, "cost": 0},
        error=None,
    )
