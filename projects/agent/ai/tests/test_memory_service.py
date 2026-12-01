"""记忆业务：抽取、去重、摘要与删除。"""

from __future__ import annotations

import json

import pytest

from agenthub_ai.api.schemas import MemoryExtractRequest, MemorySummaryRequest
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.memory.service import clear_items, delete_item, run_extraction, run_summary
from agenthub_ai.memory.store import MemoryRecord, MessageRow
from agenthub_ai.settings import get_settings
from fake_memory import FakeCompletionClient, FakeMemoryStore

SETTINGS = get_settings()


def _messages() -> list[MessageRow]:
    return [
        MessageRow(id="msg-1", role="user", content="请用简洁的回答。我叫张三。"),
        MessageRow(id="msg-2", role="assistant", content="好的，之后会先给结论。"),
    ]


def _extract_payload(**overrides) -> MemoryExtractRequest:
    payload = {
        "userId": "user-1",
        "conversationId": "conv-1",
        "messageIds": ["msg-1", "msg-2"],
        "minConfidence": 0.6,
    }
    payload.update(overrides)
    return MemoryExtractRequest(**payload)


def _llm_items(*items: dict) -> str:
    return json.dumps({"items": list(items)}, ensure_ascii=False)


@pytest.mark.asyncio
async def test_extract_creates_items_from_llm():
    store = FakeMemoryStore(messages=_messages())
    client = FakeCompletionClient(
        _llm_items(
            {
                "type": "preference",
                "key": "回答风格",
                "value": "偏好先给结论再给依据",
                "confidence": 0.92,
                "evidence_message_id": "msg-1",
            },
            {
                "type": "fact",
                "key": "个人信息",
                "value": "我的名字是张三",
                "confidence": 0.88,
                "evidence_message_id": "msg-1",
            },
        )
    )

    result = await run_extraction(
        _extract_payload(), store=store, client=client, settings=SETTINGS
    )

    assert result.created == 2
    assert result.merged == 0
    assert len(store.records) == 2
    assert {item.key for item in store.records} == {"回答风格", "个人信息"}


@pytest.mark.asyncio
async def test_extract_merges_same_key_as_update():
    store = FakeMemoryStore(messages=_messages())
    store.records.append(
        MemoryRecord(
            id="mem-old",
            user_id="user-1",
            type="preference",
            key="回答风格",
            value="偏好先给依据",
            confidence=0.8,
            status="active",
        )
    )
    client = FakeCompletionClient(
        _llm_items(
            {
                "type": "preference",
                "key": "回答风格",
                "value": "偏好先给结论再给依据",
                "confidence": 0.93,
                "evidence_message_id": "msg-1",
            }
        )
    )

    result = await run_extraction(
        _extract_payload(), store=store, client=client, settings=SETTINGS
    )

    assert result.created == 0
    assert result.merged == 1
    assert store.records[0].value == "偏好先给结论再给依据"
    assert store.records[0].confidence == 0.93


@pytest.mark.asyncio
async def test_extract_falls_back_to_rules_when_llm_fails():
    store = FakeMemoryStore(messages=_messages())
    client = FakeCompletionClient(fail=True)

    result = await run_extraction(
        _extract_payload(), store=store, client=client, settings=SETTINGS
    )

    assert result.created == 2
    assert {item.type for item in store.records} == {"preference", "fact"}


@pytest.mark.asyncio
async def test_extract_skips_when_memory_disabled():
    store = FakeMemoryStore(enabled=False, messages=_messages())
    client = FakeCompletionClient()

    result = await run_extraction(
        _extract_payload(), store=store, client=client, settings=SETTINGS
    )

    assert result.created == 0
    assert result.items == []
    assert client.calls == []


@pytest.mark.asyncio
async def test_extract_rejects_unknown_evidence():
    store = FakeMemoryStore(messages=_messages())
    client = FakeCompletionClient(
        _llm_items(
            {
                "type": "fact",
                "key": "个人信息",
                "value": "我的公司是 AgentHub",
                "confidence": 0.95,
                "evidence_message_id": "msg-missing",
            }
        )
    )

    result = await run_extraction(
        _extract_payload(), store=store, client=client, settings=SETTINGS
    )

    assert result.created == 0
    assert result.skipped == 1


@pytest.mark.asyncio
async def test_summary_returns_text_and_watermark():
    store = FakeMemoryStore(messages=_messages())
    client = FakeCompletionClient("用户在讨论差旅报销标准，偏好先给结论。")

    result = await run_summary(
        MemorySummaryRequest(
            userId="user-1",
            conversationId="conv-1",
            fromMessageId="msg-1",
            toMessageId="msg-2",
            previousSummary=None,
            maxTokens=500,
        ),
        store=store,
        client=client,
        settings=SETTINGS,
    )

    assert result.summary.startswith("用户在讨论")
    assert result.coversUpToMessageId == "msg-2"
    assert result.model == "fake-model"


@pytest.mark.asyncio
async def test_summary_without_messages_raises_20014():
    store = FakeMemoryStore(messages=[])
    client = FakeCompletionClient("摘要")

    with pytest.raises(ApiError) as exc:
        await run_summary(
            MemorySummaryRequest(userId="user-1", conversationId="conv-1", maxTokens=500),
            store=store,
            client=client,
            settings=SETTINGS,
        )

    assert exc.value.code == 20014


@pytest.mark.asyncio
async def test_summary_llm_failure_raises_20014():
    store = FakeMemoryStore(messages=_messages())
    client = FakeCompletionClient("摘要", fail=True)

    with pytest.raises(ApiError) as exc:
        await run_summary(
            MemorySummaryRequest(userId="user-1", conversationId="conv-1", maxTokens=500),
            store=store,
            client=client,
            settings=SETTINGS,
        )

    assert exc.value.code == 20014


@pytest.mark.asyncio
async def test_delete_and_clear():
    store = FakeMemoryStore(messages=_messages())
    store.records.extend(
        [
            MemoryRecord(
                id="mem-1", user_id="user-1", type="fact", key="个人信息", value="A",
                confidence=0.9, status="active",
            ),
            MemoryRecord(
                id="mem-2", user_id="user-1", type="preference", key="回答风格", value="B",
                confidence=0.8, status="active",
            ),
        ]
    )

    await delete_item(store, user_id="user-1", memory_id="mem-1")
    assert [item.id for item in store.records] == ["mem-2"]

    with pytest.raises(ApiError) as exc:
        await delete_item(store, user_id="user-1", memory_id="mem-1")
    assert exc.value.code == 50003

    assert await clear_items(store, user_id="user-1", mem_type="preference") == 1
    assert store.records == []
