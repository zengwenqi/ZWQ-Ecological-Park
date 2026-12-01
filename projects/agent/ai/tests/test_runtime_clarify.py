"""对话式检索：歧义判定、澄清输出与查询合并（docs/04 §3.12）。"""

from __future__ import annotations

import time

import pytest

from agenthub_ai.api.schemas import ChatStreamRequest, HistoryMessage
from agenthub_ai.llm.deepseek import Completion, LLMError
from agenthub_ai.runtime import engine as engine_module
from agenthub_ai.runtime.clarify import (
    CLARIFY_MARKER,
    build_clarify_answer,
    extract_pending,
    merge_query,
    plan_clarification,
)
from agenthub_ai.settings import Settings

_CLARIFY_HISTORY = [
    {
        "role": "assistant",
        "content": build_clarify_answer("怎么弄", ["住宿标准", "报销流程"]),
    }
]


class FakeSink:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict]] = []

    async def emit(self, event_type: str, payload: dict) -> None:
        self.events.append((event_type, payload))

    async def close(self) -> None:
        return None

    def types(self) -> list[str]:
        return [event_type for event_type, _ in self.events]

    def payloads(self, event_type: str) -> list[dict]:
        return [payload for name, payload in self.events if name == event_type]

    def text(self) -> str:
        return "".join(str(item.get("delta") or "") for item in self.payloads("token"))


class FakeClient:
    """澄清判定走 complete_chat；流式生成走 stream_chat，便于引擎级用例复用。"""

    available = True

    def __init__(self, reply: str = '{"ambiguous":false}', error: Exception | None = None) -> None:
        self.reply = reply
        self.error = error
        self.complete_calls: list[list[dict[str, str]]] = []

    async def complete_chat(self, messages, **_kwargs):
        self.complete_calls.append(messages)  # type: ignore[arg-type]
        if self.error is not None:
            raise self.error
        return Completion(text=self.reply, input_tokens=12, output_tokens=6, model="fake")

    async def stream_chat(self, messages, **_kwargs):
        yield Completion(text="回答", input_tokens=1, output_tokens=1)


def _settings(*, enabled: bool = True, **overrides: object) -> Settings:
    settings = Settings()
    settings.clarify.enabled = enabled
    for key, value in overrides.items():
        setattr(settings.clarify, key, value)
    return settings


def _request(
    content: str,
    *,
    kb_ids: list[str] | None = None,
    history: list[dict[str, str]] | None = None,
) -> ChatStreamRequest:
    return ChatStreamRequest(
        requestId="req-clarify-1",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content=content,
        mode="deep",
        kbIds=kb_ids if kb_ids is not None else ["kb-1"],
        history=[HistoryMessage(**item) for item in (history or [])],
        deadlineAt=int(time.time() * 1000) + 60_000,
    )


def test_default_settings_keep_clarify_disabled():
    assert Settings().clarify.enabled is False


def test_env_override_can_enable_clarify(monkeypatch):
    monkeypatch.setenv("CLARIFY__ENABLED", "true")

    assert Settings().clarify.enabled is True


@pytest.mark.asyncio
async def test_short_question_triggers_rule_clarification():
    decision = await plan_clarification("怎么弄", [], _settings())

    assert decision.needs_clarification is True
    assert decision.method == "rule"
    assert decision.reason == "too_short_no_entity"
    assert CLARIFY_MARKER in decision.answer
    assert "1. " in decision.answer
    assert len(decision.options) == 3


@pytest.mark.asyncio
async def test_clear_question_skips_clarification():
    decision = await plan_clarification("差旅住宿标准是多少？", [], _settings())

    assert decision.needs_clarification is False
    assert decision.reason == "clear"
    assert decision.question == "差旅住宿标准是多少？"


@pytest.mark.asyncio
async def test_pronoun_without_history_triggers_clarification():
    decision = await plan_clarification("这个怎么处理", [], _settings())

    assert decision.needs_clarification is True
    assert decision.reason == "pronoun_no_context"


@pytest.mark.asyncio
async def test_pronoun_with_history_is_not_clarified():
    history = [
        {"role": "user", "content": "差旅住宿怎么报销"},
        {"role": "assistant", "content": "住宿上限六百元。"},
    ]

    decision = await plan_clarification("这个怎么处理", history, _settings())

    assert decision.needs_clarification is False
    assert decision.reason == "clear"


@pytest.mark.asyncio
async def test_clarification_reply_is_merged_into_query():
    decision = await plan_clarification("住宿标准", _CLARIFY_HISTORY, _settings())

    assert decision.needs_clarification is False
    assert decision.method == "merge"
    assert decision.reason == "clarified"
    assert decision.question == "怎么弄 住宿标准"
    assert decision.rounds == 1


def test_extract_pending_stops_at_normal_answer():
    history = [
        {"role": "assistant", "content": build_clarify_answer("怎么弄", ["住宿标准"])},
        {"role": "user", "content": "住宿标准"},
        {"role": "assistant", "content": "住宿上限六百元。"},
    ]

    assert extract_pending(history, turns=3) == ("", 0)


def test_merge_query_prefers_complete_follow_up():
    merged = merge_query("怎么弄", "差旅住宿标准是多少？")

    assert merged == "差旅住宿标准是多少？"


@pytest.mark.asyncio
async def test_llm_judgement_can_request_clarification():
    client = FakeClient(
        '{"ambiguous":true,"question":"您关注哪方面？","options":["住宿标准","报销流程"]}'
    )

    decision = await plan_clarification(
        "住宿标准是多少", [], _settings(llm_enabled=True), client  # type: ignore[arg-type]
    )

    assert decision.needs_clarification is True
    assert decision.method == "llm"
    assert decision.reason == "llm_ambiguous"
    assert decision.options == ["住宿标准", "报销流程"]
    assert "您关注哪方面？" in decision.answer
    assert decision.usage["inputTokens"] == 12


@pytest.mark.asyncio
async def test_llm_can_mark_question_clear():
    client = FakeClient('{"ambiguous":false}')

    decision = await plan_clarification(
        "怎么弄", [], _settings(llm_enabled=True), client  # type: ignore[arg-type]
    )

    assert decision.needs_clarification is False
    assert decision.method == "llm"
    assert decision.reason == "llm_clear"


@pytest.mark.asyncio
async def test_llm_timeout_falls_back_to_rule():
    client = FakeClient(error=TimeoutError())

    decision = await plan_clarification(
        "怎么弄", [], _settings(llm_enabled=True), client  # type: ignore[arg-type]
    )

    assert decision.needs_clarification is True
    assert decision.method == "rule"


@pytest.mark.asyncio
async def test_llm_error_falls_back_to_rule():
    client = FakeClient(error=LLMError("模型服务暂时不可用"))

    decision = await plan_clarification(
        "怎么弄", [], _settings(llm_enabled=True), client  # type: ignore[arg-type]
    )

    assert decision.needs_clarification is True
    assert decision.method == "rule"


@pytest.mark.asyncio
async def test_llm_invalid_output_falls_back_to_rule():
    client = FakeClient("我无法判断")

    decision = await plan_clarification(
        "怎么弄", [], _settings(llm_enabled=True), client  # type: ignore[arg-type]
    )

    assert decision.needs_clarification is True
    assert decision.method == "rule"


@pytest.mark.asyncio
async def test_max_rounds_zero_disables_clarification():
    decision = await plan_clarification("怎么弄", [], _settings(max_rounds=0))

    assert decision.needs_clarification is False
    assert decision.reason == "rounds_disabled"


@pytest.mark.asyncio
async def test_engine_clarification_short_circuits_without_retrieval(monkeypatch):
    monkeypatch.setattr(engine_module, "DeepSeekClient", lambda _settings: FakeClient())

    async def fail_retrieval(*args, **kwargs):
        raise AssertionError("澄清轮不应装配或执行检索")

    monkeypatch.setattr(engine_module, "_attach_retrieval", fail_retrieval)

    async def fail_graph(*args, **kwargs):
        raise AssertionError("澄清轮不应执行图")

    monkeypatch.setattr(engine_module, "run_deep_graph", fail_graph)

    sink = FakeSink()
    await engine_module.run_turn(_request("怎么弄"), sink, _settings())  # type: ignore[arg-type]

    types = sink.types()
    assert types[:2] == ["start", "route"]
    assert types[-2:] == ["usage", "done"]
    assert "citation" not in types
    assert CLARIFY_MARKER in sink.text()
    done = sink.payloads("done")[0]
    assert done["finishReason"] == "stop"
    usage = sink.payloads("usage")[0]
    assert usage["outputTokens"] > 0


@pytest.mark.asyncio
async def test_engine_uses_merged_question_after_clarification(monkeypatch):
    monkeypatch.setattr(engine_module, "DeepSeekClient", lambda _settings: FakeClient())
    monkeypatch.setattr(engine_module, "_attach_retrieval", lambda ctx: None)
    captured: dict[str, str] = {}

    async def fake_graph(state, ctx):
        captured.update(state)
        return {"answer": "已按补充后的问句作答", "finish_reason": "stop", "usage": {"inputTokens": 3, "outputTokens": 4, "cost": 0}}

    monkeypatch.setattr(engine_module, "run_deep_graph", fake_graph)

    sink = FakeSink()
    await engine_module.run_turn(
        _request("住宿标准", history=_CLARIFY_HISTORY), sink, _settings()  # type: ignore[arg-type]
    )

    assert captured["question"] == "怎么弄 住宿标准"
    assert sink.payloads("done")[0]["finishReason"] == "stop"


@pytest.mark.asyncio
async def test_engine_keeps_question_when_clarify_disabled(monkeypatch):
    monkeypatch.setattr(engine_module, "DeepSeekClient", lambda _settings: FakeClient())
    monkeypatch.setattr(engine_module, "_attach_retrieval", lambda ctx: None)
    captured: dict[str, str] = {}

    async def fake_graph(state, ctx):
        captured.update(state)
        return {"answer": "回答", "finish_reason": "stop", "usage": {"inputTokens": 3, "outputTokens": 4, "cost": 0}}

    monkeypatch.setattr(engine_module, "run_deep_graph", fake_graph)

    sink = FakeSink()
    await engine_module.run_turn(
        _request("住宿标准", history=_CLARIFY_HISTORY), sink, _settings(enabled=False)  # type: ignore[arg-type]
    )

    assert captured["question"] == "住宿标准"
