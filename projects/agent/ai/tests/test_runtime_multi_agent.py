"""多智能体协作：规划、并行执行、聚合与开关等价性（docs/04 §3.11）。"""

from __future__ import annotations

import asyncio
import time

import pytest

from agenthub_ai.llm.deepseek import Completion, LLMError, StreamChunk
from agenthub_ai.rag.retrieve.service import Hit, RetrievalResult
from agenthub_ai.runtime import multi_agent as multi_agent_module
from agenthub_ai.runtime.graph import run_team_graph
from agenthub_ai.runtime.multi_agent import _rule_split, executors_node, planner_node
from agenthub_ai.runtime.nodes import RuntimeContext
from agenthub_ai.runtime.state import initial_state
from agenthub_ai.settings import Settings

_PLAN_TWO = (
    '{"subtasks":[{"title":"住宿标准","instruction":"住宿标准是多少","kbNeeded":true},'
    '{"title":"报销流程","instruction":"报销流程是什么","kbNeeded":true}]}'
)


class FakeSink:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict]] = []

    async def emit(self, event_type: str, payload: dict) -> None:
        self.events.append((event_type, payload))

    def types(self) -> list[str]:
        return [event_type for event_type, _ in self.events]

    def payloads(self, event_type: str) -> list[dict]:
        return [payload for name, payload in self.events if name == event_type]


def _subtask_text(messages) -> str:
    """取执行者消息中的子任务段落，避免「原始问题」关键字串扰。"""

    last = messages[-1]["content"]
    marker = "【子任务】"
    return last.split(marker, 1)[-1] if marker in last else last


class FakeClient:
    """规划/执行走 complete_chat，聚合走 stream_chat；按最后一条消息识别角色。"""

    def __init__(self, planner_text: str = _PLAN_TWO, executor_answers: dict[str, str] | None = None) -> None:
        self.planner_text = planner_text
        self.executor_answers = executor_answers or {}
        self.complete_calls: list[list[dict[str, str]]] = []
        self.stream_calls: list[list[dict[str, str]]] = []

    async def complete_chat(self, messages, **_kwargs):
        self.complete_calls.append(messages)  # type: ignore[arg-type]
        last = messages[-1]["content"]
        if "任务规划者" in last:
            return Completion(text=self.planner_text, input_tokens=10, output_tokens=5, model="fake")
        target = _subtask_text(messages)
        for keyword, answer in self.executor_answers.items():
            if keyword in target:
                return Completion(text=answer, input_tokens=10, output_tokens=5, model="fake")
        return Completion(text="子任务结论", input_tokens=10, output_tokens=5, model="fake")

    async def stream_chat(self, messages, **_kwargs):
        self.stream_calls.append(messages)  # type: ignore[arg-type]
        yield StreamChunk(delta="综合回答", finish_reason=None)
        yield StreamChunk(delta="[1][2]。", finish_reason="stop", input_tokens=40, output_tokens=12)


def _settings(*, enabled: bool = True, max_subtasks: int = 3, executor_timeout_s: float = 5.0) -> Settings:
    settings = Settings()
    settings.multi_agent.enabled = enabled
    settings.multi_agent.max_subtasks = max_subtasks
    settings.multi_agent.planner_timeout_s = 2.0
    settings.multi_agent.executor_timeout_s = executor_timeout_s
    return settings


def _request(kb_ids: list[str] | None = None):
    from agenthub_ai.api.schemas import ChatStreamRequest

    return ChatStreamRequest(
        requestId="req-team-1",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content="住宿标准是多少？报销流程是什么？",
        mode="deep",
        kbIds=kb_ids or [],
        deadlineAt=int(time.time() * 1000) + 60_000,
    )


def _context(sink: FakeSink, client: FakeClient, settings: Settings) -> RuntimeContext:
    return RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=client,  # type: ignore[arg-type]
        settings=settings,
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
        database=object(),
        embedder=object(),
        qdrant=object(),
        bm25=object(),
    )


def _hit(chunk_id: str, parent_id: str, doc_id: str, score: float, context: str) -> Hit:
    return Hit(
        chunk_id=chunk_id,
        doc_id=doc_id,
        score=score,
        snippet=context[:20],
        title="报销制度",
        page=3,
        parent_id=parent_id,
        context=context,
        heading_path="第一章/住宿",
    )


def test_default_settings_keep_single_agent():
    assert Settings().multi_agent.enabled is False


def test_env_override_can_enable_multi_agent(monkeypatch):
    monkeypatch.setenv("MULTI_AGENT__ENABLED", "true")

    assert Settings().multi_agent.enabled is True


@pytest.mark.asyncio
async def test_planner_parses_json_plan():
    client = FakeClient()
    ctx = _context(FakeSink(), client, _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)

    result = await planner_node(state, ctx)

    assert [item["instruction"] for item in result["subtasks"]] == ["住宿标准是多少", "报销流程是什么"]
    assert result["agent_stats"]["planner"]["plannerMethod"] == "llm"
    assert result["usage"] == {"inputTokens": 10, "outputTokens": 5, "cost": 0}


@pytest.mark.asyncio
async def test_planner_invalid_output_falls_back_to_rule():
    client = FakeClient(planner_text="我无法拆分这个问题")
    ctx = _context(FakeSink(), client, _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)

    result = await planner_node(state, ctx)

    assert len(result["subtasks"]) == 2
    assert result["agent_stats"]["planner"]["plannerMethod"] == "rule"
    assert result["agent_stats"]["planner"]["plannerReason"] == "invalid_plan"


@pytest.mark.asyncio
async def test_planner_timeout_falls_back_to_rule():
    class TimeoutClient(FakeClient):
        async def complete_chat(self, messages, **_kwargs):
            raise TimeoutError

    ctx = _context(FakeSink(), TimeoutClient(), _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)

    result = await planner_node(state, ctx)

    assert len(result["subtasks"]) == 2
    assert result["agent_stats"]["planner"]["plannerReason"] == "timeout"


def test_rule_split_respects_max_subtasks():
    subtasks = _rule_split("甲问题；乙问题；丙问题；丁问题；戊问题", 2)

    assert len(subtasks) == 2
    assert "；" in subtasks[-1]["instruction"]
    assert all(item["kbNeeded"] is True for item in subtasks)


def test_parse_plan_respects_max_subtasks():
    raw = '{"subtasks":[{"title":"a","instruction":"问题a"},{"title":"b","instruction":"问题b"},{"title":"c","instruction":"问题c"}]}'

    from agenthub_ai.runtime.multi_agent import _parse_plan

    assert len(_parse_plan(raw, 2)) == 2


@pytest.mark.asyncio
async def test_executors_run_subtasks_in_parallel(monkeypatch):
    async def fake_retrieve(*args, **kwargs):
        return RetrievalResult("", [], [], [], [], {})

    monkeypatch.setattr(multi_agent_module, "retrieve", fake_retrieve)

    class SlowClient(FakeClient):
        async def complete_chat(self, messages, **kwargs):
            if "任务规划者" in messages[-1]["content"]:
                return Completion(text=_PLAN_TWO, input_tokens=10, output_tokens=5)
            await asyncio.sleep(0.05)
            return Completion(text="结论", input_tokens=10, output_tokens=5)

    ctx = _context(FakeSink(), SlowClient(), _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)
    state["subtasks"] = _rule_split("住宿标准是多少？报销流程是什么？", 3)

    started = time.perf_counter()
    result = await executors_node(state, ctx)
    elapsed = time.perf_counter() - started

    assert [item["status"] for item in result["subtask_results"]] == ["success", "success"]
    assert elapsed < 0.09
    assert result["agent_stats"]["executors"]["succeeded"] == 2


@pytest.mark.asyncio
async def test_single_subtask_failure_does_not_block_others():
    class PartialClient(FakeClient):
        async def complete_chat(self, messages, **kwargs):
            if "任务规划者" in messages[-1]["content"]:
                return Completion(text=_PLAN_TWO, input_tokens=10, output_tokens=5)
            if "住宿标准" in _subtask_text(messages):
                raise LLMError("模型服务暂时不可用")
            return Completion(text="流程结论", input_tokens=10, output_tokens=5)

    ctx = _context(FakeSink(), PartialClient(), _settings())
    state = initial_state(_request(), route="deep", reason="manual", confidence=1.0)
    state["subtasks"] = _rule_split("住宿标准是多少？报销流程是什么？", 3)

    result = await executors_node(state, ctx)

    statuses = [item["status"] for item in result["subtask_results"]]
    assert statuses == ["failed", "success"]
    assert result["subtask_results"][1]["answer"] == "流程结论"
    assert result["agent_stats"]["executors"]["failed"] == 1


@pytest.mark.asyncio
async def test_executor_timeout_is_isolated():
    class SlowClient(FakeClient):
        async def complete_chat(self, messages, **kwargs):
            if "任务规划者" in messages[-1]["content"]:
                return Completion(text=_PLAN_TWO, input_tokens=10, output_tokens=5)
            await asyncio.sleep(0.2)
            return Completion(text="迟到的结论")

    ctx = _context(FakeSink(), SlowClient(), _settings(executor_timeout_s=0.01))
    state = initial_state(_request(), route="deep", reason="manual", confidence=1.0)
    state["subtasks"] = [{"index": 1, "title": "住宿标准", "instruction": "住宿标准是多少", "kbNeeded": False}]

    result = await executors_node(state, ctx)

    assert result["subtask_results"][0]["status"] == "timeout"


@pytest.mark.asyncio
async def test_aggregator_emits_renumbered_citations_before_tokens(monkeypatch):
    async def fake_retrieve(query, kb_ids, **kwargs):
        hit = _hit("c1", "p1", "d1", 0.9, "住宿上限六百元") if "住宿" in query else _hit(
            "c2", "p2", "d2", 0.8, "报销需提交发票"
        )
        return RetrievalResult(query, [], [], [], [hit], {})

    monkeypatch.setattr(multi_agent_module, "retrieve", fake_retrieve)
    client = FakeClient(executor_answers={"住宿标准": "住宿上限六百元[1]。", "报销流程": "需提交发票[1]。"})
    sink = FakeSink()
    ctx = _context(sink, client, _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)

    result = await run_team_graph(state, ctx)

    citations = sink.payloads("citation")
    assert [item["index"] for item in citations] == [1, 2]
    assert [item["chunkId"] for item in citations] == ["c1", "c2"]
    types = sink.types()
    assert types.index("citation") < types.index("token")
    assert result["answer"] == "综合回答[1][2]。"
    aggregator_user = client.stream_calls[0][-1]["content"]
    assert "住宿上限六百元[1]。" in aggregator_user
    assert "需提交发票[2]。" in aggregator_user
    assert result["retrieval_stats"]["citationCount"] == 2
    assert result["usage"] == {"inputTokens": 70, "outputTokens": 27, "cost": 0}


@pytest.mark.asyncio
async def test_tokens_emitted_only_by_aggregator(monkeypatch):
    async def fake_retrieve(*args, **kwargs):
        return RetrievalResult("", [], [], [], [], {})

    monkeypatch.setattr(multi_agent_module, "retrieve", fake_retrieve)
    client = FakeClient()
    sink = FakeSink()
    ctx = _context(sink, client, _settings())
    state = initial_state(_request(["kb-1"]), route="deep", reason="manual", confidence=1.0)

    await run_team_graph(state, ctx)

    # 规划 + 2 个执行者走非流式；只有聚合节点发射 token，且恰好两段
    assert len(client.stream_calls) == 1
    assert len(sink.payloads("token")) == 2
    assert "".join(item["delta"] for item in sink.payloads("token")) == "综合回答[1][2]。"


@pytest.mark.asyncio
async def test_without_kb_executors_use_empty_context(monkeypatch):
    called = False

    async def fake_retrieve(*args, **kwargs):
        nonlocal called
        called = True
        return RetrievalResult("", [], [], [], [], {})

    monkeypatch.setattr(multi_agent_module, "retrieve", fake_retrieve)
    client = FakeClient()
    sink = FakeSink()
    ctx = _context(sink, client, _settings())
    state = initial_state(_request([]), route="deep", reason="manual", confidence=1.0)

    result = await run_team_graph(state, ctx)

    assert called is False
    assert not sink.payloads("citation")
    assert result["retrieval_stats"]["mergedHitCount"] == 0
    assert "本轮未检索到知识库片段" in client.stream_calls[0][0]["content"]
