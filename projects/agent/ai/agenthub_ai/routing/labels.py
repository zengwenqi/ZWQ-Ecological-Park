"""意图标签与路径映射（docs/04 §4.2、docs/05 §13.1）。"""

from __future__ import annotations

from typing import Literal, get_args

IntentLabel = Literal[
    "chitchat",
    "general_qa",
    "knowledge_qa",
    "tool_task",
    "multi_step",
    "workflow_task",
]

INTENT_LABELS: frozenset[str] = frozenset(get_args(IntentLabel))

RouteName = Literal["fast", "deep"]

RouteReason = Literal["manual", "selected_kb", "classifier", "rule_fallback", "degraded"]

# 知识密集、需要工具或多步推理的意图统一走深度路径
_DEEP_INTENTS: frozenset[str] = frozenset(
    {"knowledge_qa", "tool_task", "multi_step", "workflow_task"}
)


def route_for_intent(intent: str) -> RouteName:
    return "deep" if intent in _DEEP_INTENTS else "fast"


def normalize_intent(intent: str, allowed_tool_count: int) -> IntentLabel | None:
    """工具数为 0 时不允许判为 tool_task，交由调用方按低置信处理。"""

    if intent == "tool_task" and allowed_tool_count <= 0:
        return None
    return intent  # type: ignore[return-value]
