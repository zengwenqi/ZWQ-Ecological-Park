"""快速路径上下文组装：记忆与摘要注入顺序、历史裁剪。"""

from __future__ import annotations

import pytest

from agenthub_ai.runtime.nodes import RuntimeContext, prepare_node
from agenthub_ai.settings import get_settings

SETTINGS = get_settings()


class _Sink:
    async def emit(self, event: str, data: dict) -> None:
        return None


def _ctx() -> RuntimeContext:
    return RuntimeContext(
        sink=_Sink(),
        client=object(),
        settings=SETTINGS,
        model="deepseek-chat",
        deadline_at_ms=0,
    )


def _state(**overrides) -> dict:
    state = {
        "question": "继续上一轮的差旅标准",
        "memory_snippets": ["偏好先给结论再给依据", "常用系统：订单系统"],
        "summary": "用户在讨论差旅报销标准。",
        "history": [
            {"role": "user", "content": "住宿标准是多少"},
            {"role": "assistant", "content": "一线城市 600 元"},
        ],
        "history_turns": 6,
    }
    state.update(overrides)
    return state


@pytest.mark.asyncio
async def test_prepare_injects_memory_then_summary():
    result = await prepare_node(_state(), _ctx())
    messages = result["messages"]

    assert messages[0]["role"] == "system"
    system = messages[0]["content"]
    assert system.index("<memory>") < system.index("<summary>")
    assert "偏好先给结论再给依据" in system
    assert messages[1:] == [
        {"role": "user", "content": "住宿标准是多少"},
        {"role": "assistant", "content": "一线城市 600 元"},
        {"role": "user", "content": "继续上一轮的差旅标准"},
    ]


@pytest.mark.asyncio
async def test_prepare_without_memory_keeps_plain_prompt():
    result = await prepare_node(
        _state(memory_snippets=[], summary="", history=[]),
        _ctx(),
    )

    assert result["system_prompt"].startswith(SETTINGS.llm.system_prompt)
    assert "[回复格式]" in result["system_prompt"]
    assert result["messages"] == [
        {"role": "system", "content": result["system_prompt"]},
        {"role": "user", "content": "继续上一轮的差旅标准"},
    ]


@pytest.mark.asyncio
async def test_prepare_trims_history_by_budget():
    history = [
        {"role": "user", "content": f"q{index}"} for index in range(10)
    ]
    result = await prepare_node(_state(history=history, history_turns=2), _ctx())

    # 2 轮 = 4 条消息，保留最近 4 条
    assert [item["content"] for item in result["messages"][1:-1]] == ["q6", "q7", "q8", "q9"]
