"""工作流引擎、DAG 校验与重跑预检测试（docs/04 §11、docs/05 §13.8）。"""

from __future__ import annotations

import asyncio
import json

import pytest

from agenthub_ai.api.schemas import WorkflowRerunRequest, WorkflowRunRequest
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.llm.deepseek import LLMError, StreamChunk
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.settings import get_settings
from agenthub_ai.workflow.dag import compare, parse_dag, validate
from agenthub_ai.workflow.engine import NodeResult, WorkflowEngine
from agenthub_ai.workflow.service import prepare_rerun, prepare_run
from agenthub_ai.workflow.snapshot import RunSnapshot, SnapshotStore
from agenthub_ai.workflow.store import NodeRunRecord, WorkflowRecord


class FakeStore:
    """内存仓储：覆盖引擎与预检需要的读写方法。"""

    def __init__(self) -> None:
        self.workflow: WorkflowRecord | None = None
        self.runs: dict[str, dict] = {}
        self.node_runs: dict[str, dict] = {}
        self.finished: list[dict] = []
        self.created: list[dict] = []
        self.prompts: dict[str, str] = {}

    async def load_workflow(self, workflow_id: str) -> WorkflowRecord | None:
        if self.workflow is not None and self.workflow.id == workflow_id:
            return self.workflow
        return None

    async def get_run(self, run_id: str) -> dict | None:
        return self.runs.get(run_id)

    async def create_run(
        self,
        *,
        run_id: str,
        workflow_id: str,
        workflow_version: int,
        user_id: str,
        trace_id: str,
        inputs: dict,
    ) -> None:
        if run_id in self.runs:
            raise RuntimeError("duplicate run")
        self.created.append({"runId": run_id, "workflowId": workflow_id, "traceId": trace_id})
        self.runs[run_id] = {
            "runId": run_id,
            "workflowId": workflow_id,
            "workflowVersion": workflow_version,
            "userId": user_id,
            "traceId": trace_id,
            "status": "pending",
            "inputs": dict(inputs),
            "outputs": None,
            "errorCode": None,
            "errorMessage": None,
            "durationMs": 0,
            "startedAt": None,
            "finishedAt": None,
        }

    async def mark_running(self, run_id: str) -> None:
        if run_id in self.runs:
            self.runs[run_id]["status"] = "running"

    async def finish_run(
        self,
        run_id: str,
        *,
        status: str,
        duration_ms: int,
        outputs: dict | None = None,
        error_code: str | None = None,
        error_message: str | None = None,
    ) -> None:
        self.finished.append(
            {
                "runId": run_id,
                "status": status,
                "durationMs": duration_ms,
                "outputs": outputs,
                "errorCode": error_code,
                "errorMessage": error_message,
            }
        )
        run = self.runs.setdefault(
            run_id,
            {
                "runId": run_id,
                "workflowId": "",
                "workflowVersion": 0,
                "userId": "",
                "traceId": "",
                "inputs": {},
            },
        )
        run.update(
            status=status,
            outputs=outputs,
            errorCode=error_code,
            errorMessage=error_message,
            durationMs=duration_ms,
            finishedAt=1,
        )

    async def insert_node_run(
        self,
        *,
        node_run_id: str,
        run_id: str,
        node_key: str,
        attempt: int,
        status: str,
        input_digest: str = "",
        input_json: str = "",
        started_at=None,
    ) -> None:
        self.node_runs[node_run_id] = {
            "id": node_run_id,
            "run_id": run_id,
            "node_key": node_key,
            "attempt": attempt,
            "status": status,
            "input_digest": input_digest,
            "output_digest": "",
            "error_code": None,
        }

    async def update_node_run(
        self,
        node_run_id: str,
        *,
        status: str,
        output_digest: str = "",
        output_json: str = "",
        tokens_in: int = 0,
        tokens_out: int = 0,
        duration_ms: int = 0,
        error_code: str | None = None,
        error_message: str | None = None,
        finished_at=None,
    ) -> None:
        self.node_runs[node_run_id].update(
            status=status,
            output_digest=output_digest,
            tokens_in=tokens_in,
            tokens_out=tokens_out,
            duration_ms=duration_ms,
            error_code=error_code,
            error_message=error_message,
        )

    async def list_node_runs(self, run_id: str) -> list[NodeRunRecord]:
        return [
            NodeRunRecord(
                id=row["id"],
                node_key=row["node_key"],
                attempt=row["attempt"],
                status=row["status"],
                output_digest=row["output_digest"],
                finished_at=None,
            )
            for row in self.node_runs.values()
            if row["run_id"] == run_id
        ]

    async def resolve_prompt(self, prompt_ref: str | None) -> str | None:
        return self.prompts.get(prompt_ref or "")


class MockClient:
    """无密钥客户端：引擎走本地占位输出。"""

    available = False


class StreamClient:
    """可控流式客户端，用于验证 token 分片、usage 与重试。"""

    available = True

    def __init__(self, *, fail_first: bool = False, text: str = "生成结果") -> None:
        self._fail_first = fail_first
        self._text = text
        self.calls = 0

    async def stream_chat(self, messages, *, model=None, max_tokens=None, temperature=None, tools=None, tool_choice=None):
        self.calls += 1
        if self._fail_first and self.calls == 1:
            raise LLMError("瞬时失败", retryable=True)
        yield StreamChunk(delta=self._text)
        yield StreamChunk(delta="", finish_reason="stop", input_tokens=11, output_tokens=7)


def _parse_events(frames: list[bytes]) -> list[tuple[str, dict]]:
    events: list[tuple[str, dict]] = []
    for frame in frames:
        text = frame.decode("utf-8")
        if text.startswith(": ping"):
            continue
        lines = text.strip().split("\n")
        name = lines[0].removeprefix("event: ")
        data = json.loads(lines[2].removeprefix("data: "))
        events.append((name, data))
    return events


async def _run(engine: WorkflowEngine, dag) -> tuple[list[tuple[str, dict]], int]:
    frames: list[bytes] = []

    async def consume() -> None:
        async for frame in engine.sink.stream():
            frames.append(frame)

    consumer = asyncio.create_task(consume())
    await engine.execute(dag)
    await engine.sink.close()
    await asyncio.wait_for(consumer, timeout=5)
    return _parse_events(frames), engine.sink.emitted


def _engine(store: FakeStore, *, client=None, run_id: str = "run-1", settings=None, **kwargs) -> WorkflowEngine:
    return WorkflowEngine(
        sink=EventSink(heartbeat_interval_s=60),
        settings=settings or get_settings(),
        store=store,
        snapshots=SnapshotStore(ttl_s=86400),
        client=client or MockClient(),
        run_id=run_id,
        workflow_id="wf-1",
        workflow_version=1,
        trace_id="trace-1",
        inputs={"topic": "差旅报销"},
        **kwargs,
    )


def _linear_dag():
    return parse_dag(
        {
            "version": 1,
            "nodes": [
                {"id": "n1", "type": "llm", "name": "起草", "config": {"prompt": "主题：{{inputs.topic}}"}},
                {"id": "n2", "type": "llm", "name": "润色", "config": {"prompt": "基于 {{n1.text}}"}},
            ],
            "edges": [
                {"id": "e1", "source": "n1", "target": "n2"},
            ],
        }
    )


def _branch_dag():
    return parse_dag(
        {
            "version": 1,
            "nodes": [
                {"id": "n1", "type": "llm", "name": "起草", "config": {"prompt": "hello world"}},
                {
                    "id": "c1",
                    "type": "condition",
                    "name": "判断",
                    "config": {"left": "{{n1.text}}", "op": "contains", "right": "hello"},
                },
                {"id": "t1", "type": "llm", "name": "命中", "config": {"prompt": "true branch"}},
                {"id": "f1", "type": "llm", "name": "未命中", "config": {"prompt": "false branch"}},
            ],
            "edges": [
                {"id": "e1", "source": "n1", "target": "c1"},
                {"id": "e2", "source": "c1", "target": "t1", "when": "true"},
                {"id": "e3", "source": "c1", "target": "f1", "when": "false"},
            ],
        }
    )


def _fanout_dag(branches: int = 3):
    """入口 → N 路并行分支 → 汇聚节点，用于验证 fan-out 与屏障语义。"""

    nodes = [{"id": "root", "type": "tool", "name": "入口", "config": {"server": "s", "tool": "t"}}]
    edges = []
    for index in range(1, branches + 1):
        nodes.append(
            {"id": f"b{index}", "type": "tool", "name": f"分支{index}", "config": {"server": "s", "tool": "t"}}
        )
        edges.append({"id": f"e{index}", "source": "root", "target": f"b{index}"})
    nodes.append({"id": "join", "type": "tool", "name": "汇聚", "config": {"server": "s", "tool": "t"}})
    for index in range(1, branches + 1):
        edges.append({"id": f"j{index}", "source": f"b{index}", "target": "join"})
    return parse_dag({"version": 1, "nodes": nodes, "edges": edges})


def _llm_fanout_dag():
    return parse_dag(
        {
            "version": 1,
            "nodes": [
                {"id": "root", "type": "tool", "name": "入口", "config": {"server": "s", "tool": "t"}},
                {"id": "b1", "type": "llm", "name": "分支一", "config": {"prompt": "一"}},
                {"id": "b2", "type": "llm", "name": "分支二", "config": {"prompt": "二"}},
                {"id": "join", "type": "tool", "name": "汇聚", "config": {"server": "s", "tool": "t"}},
            ],
            "edges": [
                {"id": "e1", "source": "root", "target": "b1"},
                {"id": "e2", "source": "root", "target": "b2"},
                {"id": "e3", "source": "b1", "target": "join"},
                {"id": "e4", "source": "b2", "target": "join"},
            ],
        }
    )


class _Probe:
    """替换 `_execute_node` 的可控执行器，用于观察并发峰值与取消行为。"""

    def __init__(self, delays: dict[str, float] | None = None, failures: dict[str, Exception] | None = None) -> None:
        self.active = 0
        self.peak = 0
        self.started: list[str] = []
        self.completed: list[str] = []
        self._delays = delays or {}
        self._failures = failures or {}

    async def __call__(self, node, variables, outputs) -> NodeResult:
        self.active += 1
        self.peak = max(self.peak, self.active)
        self.started.append(node.id)
        try:
            await asyncio.sleep(self._delays.get(node.id, 0.01))
            if node.id in self._failures:
                raise self._failures[node.id]
            return NodeResult({"text": f"{node.id} 输出"})
        finally:
            self.active -= 1
            self.completed.append(node.id)


def _node_states(events: list[tuple[str, dict]]) -> list[tuple[str, str]]:
    return [(data["nodeId"], data["status"]) for name, data in events if name == "workflow_node"]


def _token_owners(events: list[tuple[str, dict]]) -> list[str | None]:
    """按前端归属规则（最近一次 running）计算每个 token 的归属节点。"""

    current: str | None = None
    owners: list[str | None] = []
    for name, data in events:
        if name == "workflow_node":
            if data["status"] == "running":
                current = data["nodeId"]
            elif current == data["nodeId"]:
                current = None
        elif name == "token":
            owners.append(current)
    return owners


async def test_linear_success_emits_ordered_events() -> None:
    store = FakeStore()
    engine = _engine(store)
    events, emitted = await _run(engine, _linear_dag())

    names = [name for name, _ in events]
    assert names[0] == "start"
    assert names[-2:] == ["usage", "done"]
    assert emitted == len(events)
    assert events[0][1]["route"] == "workflow"

    node_events = [(name, data) for name, data in events if name == "workflow_node"]
    running = [data["nodeId"] for name, data in node_events if data["status"] == "running"]
    success = [data["nodeId"] for name, data in node_events if data["status"] == "success"]
    assert running == ["n1", "n2"]
    assert success == ["n1", "n2"]

    assert any(name == "token" for name, _ in events)
    usage = dict(events)["usage"]
    assert usage["inputTokens"] > 0 and usage["outputTokens"] > 0
    done = dict(events)["done"]
    assert done["finishReason"] == "stop"

    assert store.finished[-1]["status"] == "success"
    assert store.finished[-1]["outputs"]["n1"]["text"]
    assert store.finished[-1]["outputs"]["n2"]["text"]


async def test_condition_branch_skips_inactive_node() -> None:
    store = FakeStore()
    engine = _engine(store)
    events, _ = await _run(engine, _branch_dag())

    node_events = [(data["nodeId"], data["status"]) for name, data in events if name == "workflow_node"]
    assert ("c1", "success") in node_events
    assert ("t1", "success") in node_events
    assert ("f1", "skipped") in node_events
    assert dict(events)["done"]["finishReason"] == "stop"
    assert store.finished[-1]["status"] == "success"


async def test_fanout_runs_ready_branches_concurrently() -> None:
    store = FakeStore()
    engine = _engine(store)
    probe = _Probe({f"b{index}": 0.05 for index in (1, 2, 3)})
    engine._execute_node = probe

    events, _ = await _run(engine, _fanout_dag())

    assert get_settings().workflow.max_fanout == 3
    assert probe.peak == 3
    assert probe.started[0] == "root"
    assert set(probe.completed[1:4]) == {"b1", "b2", "b3"}
    assert probe.completed[-1] == "join"
    assert store.finished[-1]["status"] == "success"


async def test_fanout_respects_max_fanout_setting() -> None:
    settings = get_settings().model_copy(deep=True)
    settings.workflow.max_fanout = 1
    store = FakeStore()
    engine = _engine(store, settings=settings)
    probe = _Probe({f"b{index}": 0.02 for index in (1, 2, 3)})
    engine._execute_node = probe

    await _run(engine, _fanout_dag())

    assert probe.peak == 1
    assert store.finished[-1]["status"] == "success"


async def test_fanout_join_waits_for_all_branches() -> None:
    store = FakeStore()
    engine = _engine(store)
    probe = _Probe({f"b{index}": 0.03 for index in (1, 2, 3)})
    engine._execute_node = probe

    events, _ = await _run(engine, _fanout_dag())

    states = _node_states(events)
    join_running = states.index(("join", "running"))
    for branch in ("b1", "b2", "b3"):
        assert states.index((branch, "success")) < join_running


async def test_fanout_parallel_llm_tokens_stay_attributed() -> None:
    store = FakeStore()
    engine = _engine(store)
    inner = engine._execute_node
    probe = _Probe()

    async def dispatch(node, variables, outputs):
        if node.type == "llm":
            return await inner(node, variables, outputs)
        return await probe(node, variables, outputs)

    engine._execute_node = dispatch
    events, _ = await _run(engine, _llm_fanout_dag())

    owners = _token_owners(events)
    assert owners and set(owners) == {"b1", "b2"}

    states = _node_states(events)

    def interval(node_id: str) -> tuple[int, int]:
        return states.index((node_id, "running")), states.index((node_id, "success"))

    first, second = sorted([interval("b1"), interval("b2")])
    assert first[1] < second[0]  # 两个 LLM 节点的事件段不交错
    assert store.finished[-1]["status"] == "success"


async def test_fanout_branch_failure_cancels_siblings_and_skips_join() -> None:
    store = FakeStore()
    engine = _engine(store)
    probe = _Probe({"b1": 0.02, "b2": 0.4}, failures={"b1": ApiError(70001, "分支一失败")})
    engine._execute_node = probe

    events, _ = await _run(engine, _fanout_dag(branches=2))

    states = _node_states(events)
    assert ("b1", "failed") in states
    assert ("b2", "cancelled") in states
    assert ("join", "skipped") in states

    error = dict(events)["error"]
    assert error["code"] == 70001
    assert dict(events)["done"]["finishReason"] == "error"
    assert store.finished[-1]["status"] == "failed"
    assert store.finished[-1]["errorCode"] == "70001"


async def test_invalid_regex_fails_node_with_70001() -> None:
    store = FakeStore()
    engine = _engine(store)
    dag = parse_dag(
        {
            "version": 1,
            "nodes": [
                {"id": "c1", "type": "condition", "name": "判断", "config": {"left": "abc", "op": "regex", "right": "("}},
                {"id": "t1", "type": "llm", "name": "命中", "config": {"prompt": "ok"}},
                {"id": "f1", "type": "llm", "name": "未命中", "config": {"prompt": "no"}},
            ],
            "edges": [
                {"id": "e1", "source": "c1", "target": "t1", "when": "true"},
                {"id": "e2", "source": "c1", "target": "f1", "when": "false"},
            ],
        }
    )
    events, _ = await _run(engine, dag)

    error = dict(events)["error"]
    assert error["code"] == 70001
    assert error["retryable"] is True
    assert dict(events)["done"]["finishReason"] == "error"

    statuses = {(data["nodeId"], data["status"]) for name, data in events if name == "workflow_node"}
    assert ("c1", "failed") in statuses
    assert ("t1", "skipped") in statuses
    assert ("f1", "skipped") in statuses
    assert store.finished[-1]["status"] == "failed"
    assert store.finished[-1]["errorCode"] == "70001"


async def test_llm_retry_once_before_tokens() -> None:
    store = FakeStore()
    client = StreamClient(fail_first=True)
    engine = _engine(store, client=client)
    events, _ = await _run(engine, _linear_dag())

    assert client.calls >= 3  # 首个节点重试一次，第二个节点调用一次
    assert dict(events)["done"]["finishReason"] == "stop"
    assert dict(events)["usage"]["inputTokens"] > 0


async def test_stream_client_reports_usage() -> None:
    store = FakeStore()
    client = StreamClient(text="结果文本")
    engine = _engine(store, client=client)
    events, _ = await _run(engine, _linear_dag())

    tokens = [data["delta"] for name, data in events if name == "token"]
    assert all(len(item) <= 512 for item in tokens)
    usage = dict(events)["usage"]
    assert usage["inputTokens"] == 22 and usage["outputTokens"] == 14


def test_validate_rejects_cycle() -> None:
    dag = parse_dag(
        {
            "nodes": [
                {"id": "n1", "type": "llm", "name": "a", "config": {}},
                {"id": "n2", "type": "llm", "name": "b", "config": {}},
            ],
            "edges": [
                {"source": "n1", "target": "n2"},
                {"source": "n2", "target": "n1"},
            ],
        }
    )
    with pytest.raises(ApiError) as exc:
        validate(dag)
    assert exc.value.code == 70002


def test_validate_rejects_unknown_type() -> None:
    dag = parse_dag({"nodes": [{"id": "n1", "type": "agent", "name": "a", "config": {}}]})
    with pytest.raises(ApiError) as exc:
        validate(dag)
    assert exc.value.code == 70007


def test_validate_rejects_too_many_nodes() -> None:
    dag = parse_dag(
        {
            "nodes": [
                {"id": "n1", "type": "llm", "name": "a", "config": {}},
                {"id": "n2", "type": "llm", "name": "b", "config": {}},
            ],
            "edges": [{"source": "n1", "target": "n2"}],
        }
    )
    with pytest.raises(ApiError) as exc:
        validate(dag, max_nodes=1)
    assert exc.value.code == 70005


def test_validate_rejects_undefined_variable() -> None:
    dag = parse_dag(
        {"nodes": [{"id": "n1", "type": "llm", "name": "a", "config": {"prompt": "{{nope.x}}"}}]}
    )
    with pytest.raises(ApiError) as exc:
        validate(dag)
    assert exc.value.code == 70002


def test_validate_rejects_incomplete_condition() -> None:
    dag = parse_dag(
        {
            "nodes": [
                {"id": "c1", "type": "condition", "name": "判断", "config": {"left": "a", "op": "eq", "right": "a"}},
                {"id": "t1", "type": "llm", "name": "t", "config": {}},
            ],
            "edges": [{"source": "c1", "target": "t1", "when": "true"}],
        }
    )
    with pytest.raises(ApiError) as exc:
        validate(dag)
    assert exc.value.code == 70002


def test_digest_fits_column_limit() -> None:
    from agenthub_ai.workflow.dag import digest

    text = digest("x" * 20000)
    assert len(text) <= 2048
    assert "截断" in text


def test_compare_numeric_and_contains() -> None:
    assert compare("12", "gt", 10) is True
    assert compare("abc", "contains", "b") is True
    assert compare("  ", "empty", None) is True
    with pytest.raises(ApiError) as exc:
        compare("x", "gt", 1)
    assert exc.value.code == 70001


def _workflow_record(dag: str, version: int = 1) -> WorkflowRecord:
    return WorkflowRecord(id="wf-1", version=version, dag_json=dag, owner_id="user-1", name="测试工作流")


def _request(**overrides) -> WorkflowRunRequest:
    data = {
        "traceId": "trace-1",
        "runId": "run-1",
        "workflowId": "wf-1",
        "workflowVersion": 1,
        "userId": "user-1",
        "inputs": {"topic": "差旅报销"},
    }
    data.update(overrides)
    return WorkflowRunRequest(**data)


async def test_prepare_run_version_mismatch() -> None:
    store = FakeStore()
    store.workflow = _workflow_record(json.dumps({"nodes": [_llm_node("n1")]}), version=2)
    with pytest.raises(ApiError) as exc:
        await prepare_run(
            _request(workflowVersion=1), store=store, snapshots=SnapshotStore(), settings=get_settings()
        )
    assert exc.value.code == 70013


async def test_prepare_run_duplicate_run() -> None:
    store = FakeStore()
    store.workflow = _workflow_record(json.dumps({"nodes": [_llm_node("n1")]}))
    store.runs["run-1"] = {"runId": "run-1", "status": "pending"}
    with pytest.raises(ApiError) as exc:
        await prepare_run(_request(), store=store, snapshots=SnapshotStore(), settings=get_settings())
    assert exc.value.code == 70010


async def test_prepare_run_missing_workflow() -> None:
    with pytest.raises(ApiError) as exc:
        await prepare_run(_request(), store=FakeStore(), snapshots=SnapshotStore(), settings=get_settings())
    assert exc.value.code == 70003


async def test_prepare_run_resume_requires_snapshot() -> None:
    dag = {"nodes": [_llm_node("n1"), _llm_node("n2")], "edges": [{"source": "n1", "target": "n2"}]}
    store = FakeStore()
    store.workflow = _workflow_record(json.dumps(dag))
    with pytest.raises(ApiError) as exc:
        await prepare_run(
            _request(resumeFromNodeId="n2"), store=store, snapshots=SnapshotStore(), settings=get_settings()
        )
    assert exc.value.code == 70009


async def test_prepare_run_creates_pending_run() -> None:
    dag = {"nodes": [_llm_node("n1")]}
    store = FakeStore()
    store.workflow = _workflow_record(json.dumps(dag))
    prepared = await prepare_run(_request(), store=store, snapshots=SnapshotStore(), settings=get_settings())

    assert prepared.run_id == "run-1"
    assert prepared.attempt == 1 and prepared.start_index == -1
    assert store.runs["run-1"]["status"] == "pending"
    assert store.created[0]["traceId"] == "trace-1"


def _llm_node(node_id: str, prompt: str = "hello") -> dict:
    return {"id": node_id, "type": "llm", "name": node_id, "config": {"prompt": prompt}}


def _rerun_store(*, status: str = "failed", attempts: int = 1) -> FakeStore:
    dag = {
        "nodes": [_llm_node("n1"), _llm_node("n2", "基于 {{n1.text}}")],
        "edges": [{"source": "n1", "target": "n2"}],
    }
    store = FakeStore()
    store.workflow = _workflow_record(json.dumps(dag))
    store.runs["run-1"] = {
        "runId": "run-1",
        "workflowId": "wf-1",
        "workflowVersion": 1,
        "userId": "user-1",
        "traceId": "trace-1",
        "status": status,
        "inputs": {"topic": "差旅报销"},
        "outputs": None,
        "errorCode": None,
        "errorMessage": None,
        "durationMs": 10,
        "startedAt": 1,
        "finishedAt": 2,
    }
    store.node_runs["nr-1"] = {
        "id": "nr-1",
        "run_id": "run-1",
        "node_key": "n1",
        "attempt": attempts,
        "status": "success",
        "input_digest": "",
        "output_digest": "",
        "error_code": None,
    }
    store.node_runs["nr-2"] = {
        "id": "nr-2",
        "run_id": "run-1",
        "node_key": "n2",
        "attempt": attempts,
        "status": "failed",
        "input_digest": "",
        "output_digest": "",
        "error_code": "70001",
    }
    return store


async def _save_snapshot(snapshots: SnapshotStore, *, run_id: str = "run-1") -> None:
    await snapshots.save(
        RunSnapshot(
            run_id=run_id,
            workflow_id="wf-1",
            workflow_version=1,
            outputs={"n1": {"text": "上游结果"}},
            statuses={"n1": "success", "n2": "failed"},
            failed_node_ids=["n2"],
            attempt=1,
        )
    )


async def test_prepare_rerun_reuses_upstream_outputs() -> None:
    store = _rerun_store()
    snapshots = SnapshotStore(ttl_s=86400)
    await _save_snapshot(snapshots)

    prepared = await prepare_rerun(
        "run-1",
        WorkflowRerunRequest(traceId="trace-1", fromNodeId="n2"),
        store=store,
        snapshots=snapshots,
        settings=get_settings(),
    )
    assert prepared.attempt == 2
    assert prepared.start_index == 1
    assert prepared.reuse_outputs == {"n1": {"text": "上游结果"}}
    assert prepared.reuse_statuses == {"n1": "success"}
    assert prepared.inputs == {"topic": "差旅报销"}


async def test_prepare_rerun_rejects_non_terminal_run() -> None:
    store = _rerun_store(status="success")
    with pytest.raises(ApiError) as exc:
        await prepare_rerun(
            "run-1",
            WorkflowRerunRequest(fromNodeId="n2"),
            store=store,
            snapshots=SnapshotStore(),
            settings=get_settings(),
        )
    assert exc.value.code == 70010


async def test_prepare_rerun_rejects_upstream_start() -> None:
    store = _rerun_store()
    snapshots = SnapshotStore(ttl_s=86400)
    await _save_snapshot(snapshots)
    with pytest.raises(ApiError) as exc:
        await prepare_rerun(
            "run-1",
            WorkflowRerunRequest(fromNodeId="n1"),
            store=store,
            snapshots=snapshots,
            settings=get_settings(),
        )
    assert exc.value.code == 70004


async def test_prepare_rerun_rejects_expired_snapshot() -> None:
    store = _rerun_store()
    with pytest.raises(ApiError) as exc:
        await prepare_rerun(
            "run-1",
            WorkflowRerunRequest(fromNodeId="n2"),
            store=store,
            snapshots=SnapshotStore(),
            settings=get_settings(),
        )
    assert exc.value.code == 70009


async def test_prepare_rerun_rejects_attempt_limit() -> None:
    store = _rerun_store(attempts=get_settings().workflow.max_rerun_attempts)
    snapshots = SnapshotStore(ttl_s=86400)
    await _save_snapshot(snapshots)
    with pytest.raises(ApiError) as exc:
        await prepare_rerun(
            "run-1",
            WorkflowRerunRequest(fromNodeId="n2"),
            store=store,
            snapshots=snapshots,
            settings=get_settings(),
        )
    assert exc.value.code == 70010


async def test_prepare_rerun_missing_run() -> None:
    with pytest.raises(ApiError) as exc:
        await prepare_rerun(
            "run-x",
            WorkflowRerunRequest(fromNodeId="n2"),
            store=FakeStore(),
            snapshots=SnapshotStore(),
            settings=get_settings(),
        )
    assert exc.value.code == 70006
