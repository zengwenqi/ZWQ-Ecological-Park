"""记忆测试替身：内存版存储与可编排的模型客户端。"""

from __future__ import annotations

from dataclasses import replace
from typing import Sequence

from agenthub_ai.llm.deepseek import Completion
from agenthub_ai.memory.rules import normalize_text
from agenthub_ai.memory.store import MemoryRecord, MessageRow


class FakeMemoryStore:
    def __init__(
        self,
        *,
        enabled: bool = True,
        messages: Sequence[MessageRow] | None = None,
    ) -> None:
        self.enabled = enabled
        self.messages = list(messages or [])
        self.records: list[MemoryRecord] = []
        self.archived = 0

    async def is_memory_enabled(self, user_id: str) -> bool:
        return self.enabled

    async def active_count(self, user_id: str) -> int:
        return len(self.records)

    async def find_active_by_key(self, user_id: str, key: str) -> MemoryRecord | None:
        return next((item for item in self.records if item.key == key), None)

    async def find_active_by_value(self, user_id: str, value: str) -> MemoryRecord | None:
        target = normalize_text(value)
        return next(
            (item for item in self.records if normalize_text(item.value) == target),
            None,
        )

    async def insert(self, record: MemoryRecord) -> None:
        self.records.append(record)

    async def update_value(
        self,
        memory_id: str,
        *,
        value: str,
        confidence: float,
        conversation_id: str | None,
        message_id: str | None,
    ) -> None:
        for index, item in enumerate(self.records):
            if item.id == memory_id:
                self.records[index] = replace(item, value=value, confidence=confidence)

    async def touch(self, memory_id: str) -> None:
        return None

    async def archive_oldest(self, user_id: str) -> None:
        self.archived += 1
        if self.records:
            self.records.pop(0)

    async def delete_item(self, user_id: str, memory_id: str) -> int:
        before = len(self.records)
        self.records = [item for item in self.records if item.id != memory_id]
        return before - len(self.records)

    async def clear(self, user_id: str, mem_type: str | None = None) -> int:
        before = len(self.records)
        if mem_type:
            self.records = [item for item in self.records if item.type != mem_type]
        else:
            self.records = []
        return before - len(self.records)

    async def fetch_messages(
        self, conversation_id: str, message_ids: Sequence[str]
    ) -> list[MessageRow]:
        wanted = set(message_ids)
        return [item for item in self.messages if item.id in wanted]

    async def fetch_range(
        self,
        conversation_id: str,
        from_message_id: str | None,
        to_message_id: str | None,
        limit: int = 40,
    ) -> list[MessageRow]:
        return self.messages[:limit]


class FakeCompletionClient:
    """按预设返回文本；`fail` 为 True 时模拟模型不可用。"""

    def __init__(self, text: str = "", *, available: bool = True, fail: bool = False) -> None:
        self.text = text
        self.available = available
        self.fail = fail
        self.calls: list[list[dict[str, str]]] = []

    async def complete_chat(self, messages, **kwargs) -> Completion:
        from agenthub_ai.llm.deepseek import LLMError

        self.calls.append(list(messages))
        if self.fail:
            raise LLMError("mock failure", code=90001, retryable=False)
        return Completion(text=self.text, input_tokens=12, output_tokens=6, model="fake-model")
