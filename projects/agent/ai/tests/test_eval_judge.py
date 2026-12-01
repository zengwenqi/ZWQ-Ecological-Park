"""judge 调用、缓存与失败重试测试（docs/04 §10.5、§10.6）。"""

from __future__ import annotations

import pytest

from agenthub_ai.eval.judge import (
    JudgeCache,
    JudgeError,
    build_cache_key,
    judge_case,
    judge_faithfulness,
    judge_relevancy,
)
from agenthub_ai.llm.deepseek import Completion
from agenthub_ai.settings import get_settings


class FakeJudgeClient:
    """按顺序返回预设文本，并记录调用次数。"""

    def __init__(self, responses: list[str]) -> None:
        self._responses = list(responses)
        self.calls: list[list[dict[str, str]]] = []

    async def complete_chat(self, messages, **_: object) -> Completion:
        self.calls.append(list(messages))
        text = self._responses.pop(0) if self._responses else "{}"
        return Completion(text=text, model="fake")


def _settings():
    return get_settings()


@pytest.mark.asyncio
async def test_judge_case_success_and_cache_hit() -> None:
    client = FakeJudgeClient(
        [
            '{"claims":[{"text":"a","label":"supported"}],"supported":1,"total":1}',
            '{"score":4,"reason":"ok"}',
            '{"labels":[true,false]}',
        ]
    )
    cache = JudgeCache()
    outcome = await judge_case(
        "差旅标准",
        "每晚不超过 600 元[1]",
        "[1] 一线城市 600 元",
        ["c1"],
        client=client,
        model="fake",
        settings=_settings(),
        cache=cache,
    )
    assert outcome.faithfulness == 1.0
    assert outcome.relevancy == 0.75
    assert outcome.context_precision == 0.5
    assert len(client.calls) == 3

    again = await judge_case(
        "差旅标准",
        "每晚不超过 600 元[1]",
        "[1] 一线城市 600 元",
        ["c1"],
        client=client,
        model="fake",
        settings=_settings(),
        cache=cache,
    )
    assert again == outcome
    assert len(client.calls) == 3


@pytest.mark.asyncio
async def test_judge_parse_retry_once() -> None:
    client = FakeJudgeClient(
        [
            "这不是 JSON",
            '{"claims":[],"supported":0,"total":0}',
        ]
    )
    cache = JudgeCache()
    value = await judge_faithfulness(
        "q",
        "a",
        "ctx",
        client=client,
        model="fake",
        settings=_settings(),
        cache=cache,
    )
    assert value == 1.0
    assert len(client.calls) == 2
    assert client.calls[1][-1]["role"] == "user"


@pytest.mark.asyncio
async def test_judge_parse_failure_raises() -> None:
    client = FakeJudgeClient(["bad", "still bad"])
    with pytest.raises(JudgeError):
        await judge_relevancy(
            "q",
            "a",
            client=client,
            model="fake",
            settings=_settings(),
            cache=JudgeCache(),
        )


@pytest.mark.asyncio
async def test_no_context_shortcut_skips_faithfulness() -> None:
    client = FakeJudgeClient(['{"score":1,"reason":"空"}'])
    outcome = await judge_case(
        "q",
        "未找到相关信息",
        "",
        [],
        client=client,
        model="fake",
        settings=_settings(),
        cache=JudgeCache(),
    )
    assert outcome.faithfulness == 1.0
    assert outcome.relevancy == 0.0
    assert outcome.context_precision == 0.0
    assert len(client.calls) == 1


def test_cache_key_stable_and_model_sensitive() -> None:
    first = build_cache_key("faithfulness", "q", "a", "c", "m1")
    second = build_cache_key("faithfulness", "q", "a", "c", "m1")
    third = build_cache_key("faithfulness", "q", "a", "c", "m2")
    assert first == second
    assert first != third
    assert first.startswith("agenthub:judge:")


@pytest.mark.asyncio
async def test_cache_expiry() -> None:
    now = {"value": 100.0}
    cache = JudgeCache(ttl_s=10, clock=lambda: now["value"])
    await cache.set("k", {"value": 1})
    assert await cache.get("k") == {"value": 1}
    now["value"] = 120.0
    assert await cache.get("k") is None
