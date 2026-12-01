"""意图分类：Prompt 组装、输出解析与超时降级。"""

from __future__ import annotations

import asyncio

import pytest

from agenthub_ai.api.schemas import RouteRequest
from agenthub_ai.llm.deepseek import StreamChunk
from agenthub_ai.routing.classifier import (
    ClassificationError,
    build_prompt,
    classify,
    format_last_turn,
    parse_classification,
)
from agenthub_ai.routing.labels import normalize_intent, route_for_intent
from agenthub_ai.settings import Settings


class FakeClient:
    available = True

    def __init__(self, text: str = "", delay: float = 0.0) -> None:
        self._text = text
        self._delay = delay
        self.kwargs: dict = {}
        self.messages: list[dict[str, str]] = []

    async def stream_chat(self, messages, *, model=None, **kwargs):
        self.messages = messages
        self.kwargs = kwargs
        if self._delay:
            await asyncio.sleep(self._delay)
        yield StreamChunk(delta=self._text)


def _request(**overrides) -> RouteRequest:
    payload = {
        "question": "按上传的手册，退款流程是什么",
        "hasKbSelection": False,
        "attachmentCount": 0,
        "allowedToolCount": 3,
        "history": [
            {"role": "user", "content": "你好"},
            {"role": "assistant", "content": "你好，有什么可以帮你？"},
        ],
    }
    payload.update(overrides)
    return RouteRequest(**payload)


def test_build_prompt_contains_question_and_context():
    prompt = build_prompt("退款流程是什么", "user: 你好\nassistant: 你好")

    assert "<question>退款流程是什么</question>" in prompt
    assert "<context>user: 你好" in prompt
    assert '{"label":"<类别>","confidence":0.0,"reason":"<20字以内>"}' in prompt


def test_format_last_turn_keeps_latest_two_messages():
    request = _request()

    assert format_last_turn(request.history) == "user: 你好\nassistant: 你好，有什么可以帮你？"
    assert format_last_turn([]) == "无"


def test_parse_classification_plain_json():
    result = parse_classification('{"label":"knowledge_qa","confidence":0.86,"reason":"文档问题"}')

    assert result.label == "knowledge_qa"
    assert result.confidence == 0.86
    assert result.reason == "文档问题"


def test_parse_classification_fenced_json():
    text = '```json\n{"label":"chitchat","confidence":0.92,"reason":"问候"}\n```'

    result = parse_classification(text)

    assert result.label == "chitchat"
    assert result.confidence == 0.92


def test_parse_classification_regex_fallback():
    text = '分类结果：{"label":"general_qa", "confidence":0.75'

    result = parse_classification(text)

    assert result.label == "general_qa"
    assert result.confidence == 0.75


@pytest.mark.parametrize(
    "text",
    [
        "",
        "无法判断",
        '{"label":"unknown","confidence":0.9}',
        '{"label":"general_qa","confidence":1.5}',
        '{"label":"general_qa","confidence":"高"}',
    ],
)
def test_parse_classification_rejects_invalid_output(text):
    with pytest.raises(ClassificationError):
        parse_classification(text)


@pytest.mark.asyncio
async def test_classify_uses_low_temperature_and_token_limit():
    client = FakeClient('{"label":"knowledge_qa","confidence":0.86,"reason":"文档问题"}')

    result = await classify(_request(), client=client, settings=Settings())

    assert result.label == "knowledge_qa"
    assert client.kwargs["temperature"] == 0.0
    assert client.kwargs["max_tokens"] == 80
    assert "按上传的手册" in client.messages[0]["content"]


@pytest.mark.asyncio
async def test_classify_raises_when_timeout():
    class NoKeyClient:
        available = False

    with pytest.raises(ClassificationError):
        await classify(_request(), client=NoKeyClient(), settings=Settings())

    slow_client = FakeClient('{"label":"chitchat","confidence":0.9}', delay=0.3)
    settings = Settings(routing={"classifier_timeout_s": 0.05})

    with pytest.raises(ClassificationError, match="分类超时"):
        await classify(_request(), client=slow_client, settings=settings)


def test_intent_mapping_and_tool_guard():
    assert route_for_intent("chitchat") == "fast"
    assert route_for_intent("general_qa") == "fast"
    assert route_for_intent("knowledge_qa") == "deep"
    assert route_for_intent("workflow_task") == "deep"

    assert normalize_intent("tool_task", 3) == "tool_task"
    assert normalize_intent("tool_task", 0) is None
    assert normalize_intent("knowledge_qa", 0) == "knowledge_qa"
