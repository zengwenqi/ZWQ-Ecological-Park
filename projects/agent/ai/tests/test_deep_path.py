"""深度路径：检索装箱、引用事件、检索失败降级。"""

from __future__ import annotations

import time

import pytest

from agenthub_ai.llm.deepseek import StreamChunk
from agenthub_ai.rag.pack import Citation, pack_context
from agenthub_ai.rag.retrieve.service import Hit, RetrievalResult
from agenthub_ai.runtime import nodes as nodes_module
from agenthub_ai.runtime.graph import run_deep_graph
from agenthub_ai.runtime.nodes import RuntimeContext
from agenthub_ai.runtime.state import initial_state
from agenthub_ai.settings import Settings


class FakeSink:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict]] = []

    async def emit(self, event_type: str, payload: dict) -> None:
        self.events.append((event_type, payload))


class FakeClient:
    def __init__(self) -> None:
        self.messages: list[dict[str, str]] = []

    async def stream_chat(self, messages, *, model=None, **kwargs):
        self.messages = list(messages)
        yield StreamChunk(delta="根据制度，", finish_reason=None)
        yield StreamChunk(delta="住宿标准为五百元[1]。", finish_reason="stop",
                          input_tokens=40, output_tokens=12)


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


def _request(kb_ids: list[str]):
    from agenthub_ai.api.schemas import ChatStreamRequest

    return ChatStreamRequest(
        requestId="req-deep-1",
        userId="user-1",
        conversationId="conv-1",
        userMessageId="msg-user-1",
        assistantMessageId="msg-assistant-1",
        content="住宿标准是多少",
        mode="deep",
        kbIds=kb_ids,
        deadlineAt=int(time.time() * 1000) + 60_000,
    )


def _context(sink: FakeSink) -> RuntimeContext:
    return RuntimeContext(
        sink=sink,  # type: ignore[arg-type]
        client=FakeClient(),  # type: ignore[arg-type]
        settings=Settings(),
        model="deepseek-chat",
        deadline_at_ms=int(time.time() * 1000) + 60_000,
        database=object(),
        embedder=object(),
        qdrant=object(),
        bm25=object(),
    )


def test_pack_context_dedupes_parent_and_limits_docs():
    hits = [
        _hit("c1", "p1", "d1", 0.91, "父块一正文"),
        _hit("c2", "p1", "d1", 0.88, "同一父块的另一个子块"),
        _hit("c3", "p2", "d2", 0.80, "父块二正文"),
        _hit("c4", "p3", "d3", 0.70, "父块三正文"),
        _hit("c5", "p4", "d4", 0.60, "父块四正文"),
    ]

    packed = pack_context(hits)

    assert [citation.parent_id for citation in packed.citations] == ["p1", "p2", "p3"]
    assert [citation.index for citation in packed.citations] == [1, 2, 3]
    assert packed.citations[0].chunk_id == "c1"
    assert packed.block.startswith("<context>\n[1] 来源：《报销制度》 第 3 页")
    assert packed.skipped == 1


def test_pack_context_skips_over_budget_block():
    hits = [
        _hit("c1", "p1", "d1", 0.9, "一" * 30),
        _hit("c2", "p2", "d2", 0.8, "二" * 5),
    ]

    packed = pack_context(hits, budget_tokens=20)

    assert [citation.parent_id for citation in packed.citations] == ["p2"]
    assert packed.skipped == 1


def test_citation_payload_matches_sse_contract():
    citation = Citation(1, "d1", "c1", "p1", "报销制度", 3, 0.9123,
                        "片段" * 200, "第一章/住宿")

    payload = citation.event_payload()

    assert payload["index"] == 1
    assert payload["parentId"] == "p1"
    assert payload["score"] == 0.912
    assert len(payload["snippet"]) == 300
    assert payload["headingPath"] == "第一章/住宿"


@pytest.mark.asyncio
async def test_deep_graph_emits_citation_before_tokens(monkeypatch):
    async def fake_retrieve(*args, **kwargs):
        return RetrievalResult(
            rewritten="住宿标准",
            dense=[], sparse=[], fused=[],
            reranked=[_hit("c1", "p1", "d1", 0.91, "一线城市住宿标准为每人每晚不超过六百元。")],
            timings={},
        )

    monkeypatch.setattr(nodes_module, "retrieve", fake_retrieve)
    sink = FakeSink()
    ctx = _context(sink)
    state = initial_state(_request(["kb-1"]), route="deep", reason="selected_kb", confidence=1.0)

    result = await run_deep_graph(state, ctx)

    types = [event_type for event_type, _ in sink.events]
    assert types.index("citation") < types.index("token")
    citation = next(payload for event_type, payload in sink.events if event_type == "citation")
    assert citation["index"] == 1
    assert citation["chunkId"] == "c1"
    assert citation["parentId"] == "p1"
    assert "一线城市住宿标准" in citation["snippet"]
    assert result["answer"].endswith("[1]。")
    system_prompt = ctx.client.messages[0]["content"]  # type: ignore[attr-defined]
    assert "<context>" in system_prompt
    assert "[1] 来源：《报销制度》 第 3 页" in system_prompt
    assert result["usage"] == {"inputTokens": 40, "outputTokens": 12, "cost": 0}


@pytest.mark.asyncio
async def test_deep_graph_without_kb_skips_retrieval(monkeypatch):
    called = False

    async def fake_retrieve(*args, **kwargs):
        nonlocal called
        called = True
        return RetrievalResult("", [], [], [], [], {})

    monkeypatch.setattr(nodes_module, "retrieve", fake_retrieve)
    sink = FakeSink()
    ctx = _context(sink)
    state = initial_state(_request([]), route="deep", reason="manual", confidence=1.0)

    result = await run_deep_graph(state, ctx)

    assert called is False
    assert not [payload for event_type, payload in sink.events if event_type == "citation"]
    assert result["answer"]
    assert "本轮未检索到知识库片段" in ctx.client.messages[0]["content"]  # type: ignore[attr-defined]


@pytest.mark.asyncio
async def test_retrieve_failure_degrades_to_no_context(monkeypatch):
    async def broken_retrieve(*args, **kwargs):
        raise RuntimeError("qdrant down")

    monkeypatch.setattr(nodes_module, "retrieve", broken_retrieve)
    sink = FakeSink()
    ctx = _context(sink)
    state = initial_state(_request(["kb-1"]), route="deep", reason="selected_kb", confidence=1.0)

    result = await run_deep_graph(state, ctx)

    assert not [payload for event_type, payload in sink.events if event_type == "citation"]
    assert result["retrieval_stats"] == {"skipped": "failed"}
    assert result["answer"]
    assert "本轮未检索到知识库片段" in ctx.client.messages[0]["content"]  # type: ignore[attr-defined]
