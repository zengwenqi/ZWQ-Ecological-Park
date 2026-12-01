"""工作流运行编排：I-19 运行、I-21 重跑与 I-20 详情（docs/05 §13.8）。"""

from __future__ import annotations

import logging
import time
from dataclasses import dataclass, field
from typing import Any

from agenthub_ai.api.schemas import WorkflowRerunRequest, WorkflowRunRequest
from agenthub_ai.infra.errors import ApiError
from agenthub_ai.settings import Settings
from agenthub_ai.workflow.dag import DagDefinition, parse_dag, topo_order, validate
from agenthub_ai.workflow.snapshot import SnapshotStore
from agenthub_ai.workflow.store import (
    STATUS_CANCELLED,
    STATUS_FAILED,
    STATUS_SKIPPED,
    STATUS_SUCCESS,
    NodeRunRecord,
    WorkflowRecord,
    WorkflowStore,
)

logger = logging.getLogger(__name__)


@dataclass(slots=True)
class PreparedRun:
    """预检通过后的执行参数，直接交给引擎。"""

    run_id: str
    workflow_id: str
    workflow_version: int
    trace_id: str
    inputs: dict[str, Any]
    dag: DagDefinition
    attempt: int = 1
    start_index: int = -1
    reuse_outputs: dict[str, Any] = field(default_factory=dict)
    reuse_statuses: dict[str, str] = field(default_factory=dict)


async def prepare_run(
    payload: WorkflowRunRequest,
    *,
    store: WorkflowStore,
    snapshots: SnapshotStore,
    settings: Settings,
) -> PreparedRun:
    """I-19 预检：版本、幂等、DAG 校验与可选中途恢复。"""

    workflow = await store.load_workflow(payload.workflowId)
    if workflow is None:
        raise ApiError(70003, "工作流不存在或无权访问")
    if payload.workflowVersion is not None and payload.workflowVersion != workflow.version:
        raise ApiError(70013, f"工作流定义版本不一致：期望 {payload.workflowVersion}，实际 {workflow.version}")

    if await store.get_run(payload.runId) is not None:
        raise ApiError(70010, "运行已存在，请勿重复提交")

    dag = parse_dag(workflow.dag_json)
    validate(dag, max_nodes=settings.workflow.max_nodes)

    start_index = -1
    reuse_outputs: dict[str, Any] = {}
    reuse_statuses: dict[str, str] = {}
    if payload.resumeFromNodeId:
        order = topo_order(dag)
        if payload.resumeFromNodeId not in order:
            raise ApiError(70004, f"节点不存在：{payload.resumeFromNodeId}")
        start_index = order.index(payload.resumeFromNodeId)
        snapshot = await snapshots.load(payload.runId)
        if snapshot is None or _expired(snapshot.saved_at, settings.workflow.snapshot_ttl_s):
            raise ApiError(70009, "重跑快照已过期")
        reuse_outputs, reuse_statuses = _reuse(snapshot.outputs, snapshot.statuses, order, start_index)

    trace_id = (payload.traceId or payload.runId)[:32]
    try:
        await store.create_run(
            run_id=payload.runId,
            workflow_id=workflow.id,
            workflow_version=workflow.version,
            user_id=payload.userId,
            trace_id=trace_id,
            inputs=payload.inputs,
        )
    except Exception as exc:  # noqa: BLE001 - 唯一键冲突视为重复提交
        logger.warning("workflow_run_create_failed: %s", exc, extra={"event": "workflow_run_create_failed"})
        raise ApiError(70010, "运行已存在，请勿重复提交") from exc

    return PreparedRun(
        run_id=payload.runId,
        workflow_id=workflow.id,
        workflow_version=workflow.version,
        trace_id=trace_id,
        inputs=dict(payload.inputs),
        dag=dag,
        attempt=1,
        start_index=start_index,
        reuse_outputs=reuse_outputs,
        reuse_statuses=reuse_statuses,
    )


async def prepare_rerun(
    run_id: str,
    payload: WorkflowRerunRequest,
    *,
    store: WorkflowStore,
    snapshots: SnapshotStore,
    settings: Settings,
) -> PreparedRun:
    """I-21 预检：状态、重跑起点、次数上限与快照有效性。"""

    run = await store.get_run(run_id)
    if run is None:
        raise ApiError(70006, "工作流运行不存在")
    if run["status"] not in (STATUS_FAILED, STATUS_CANCELLED):
        raise ApiError(70010, "仅失败或已取消的运行可重跑")

    workflow: WorkflowRecord | None = await store.load_workflow(run["workflowId"])
    if workflow is None:
        raise ApiError(70003, "工作流不存在或无权访问")
    dag = parse_dag(workflow.dag_json)
    validate(dag, max_nodes=settings.workflow.max_nodes)

    order = topo_order(dag)
    from_node = payload.resumeFromNodeId or payload.fromNodeId
    if from_node not in order:
        raise ApiError(70004, f"节点不存在：{from_node}")
    start_index = order.index(from_node)

    previous = await store.list_node_runs(run_id)
    max_attempt = max((row.attempt for row in previous), default=0)
    if max_attempt >= settings.workflow.max_rerun_attempts:
        raise ApiError(70010, "重跑次数已达上限，请新建运行")
    _require_rerun_start(dag, previous, from_node)

    snapshot = await snapshots.load(run_id)
    if snapshot is None or _expired(snapshot.saved_at, settings.workflow.snapshot_ttl_s):
        raise ApiError(70009, "重跑快照已过期")
    reuse_outputs, reuse_statuses = _reuse(snapshot.outputs, snapshot.statuses, order, start_index)

    return PreparedRun(
        run_id=run_id,
        workflow_id=workflow.id,
        workflow_version=workflow.version,
        trace_id=(payload.traceId or run["traceId"] or run_id)[:32],
        inputs=dict(run["inputs"] or {}),
        dag=dag,
        attempt=max_attempt + 1,
        start_index=start_index,
        reuse_outputs=reuse_outputs,
        reuse_statuses=reuse_statuses,
    )


async def get_run_detail(run_id: str, *, store: WorkflowStore) -> dict[str, Any]:
    """I-20 运行详情；不存在返回 70006。"""

    run = await store.get_run(run_id)
    if run is None:
        raise ApiError(70006, "工作流运行不存在")
    return {
        "runId": run["runId"],
        "workflowId": run["workflowId"],
        "workflowVersion": run["workflowVersion"],
        "status": run["status"],
        "inputs": run["inputs"],
        "outputs": run["outputs"],
        "errorCode": run["errorCode"],
        "errorMessage": run["errorMessage"],
        "durationMs": run["durationMs"],
        "startedAt": run["startedAt"],
        "finishedAt": run["finishedAt"],
    }


def _reuse(
    outputs: dict[str, Any],
    statuses: dict[str, str],
    order: list[str],
    start_index: int,
) -> tuple[dict[str, Any], dict[str, str]]:
    """只复用起点之前、且已成功的上游输出；跳过节点保留 skipped 状态。"""

    reuse_outputs: dict[str, Any] = {}
    reuse_statuses: dict[str, str] = {}
    for index, node_key in enumerate(order):
        if index >= start_index:
            break
        status = statuses.get(node_key)
        if status == STATUS_SUCCESS and node_key in outputs:
            reuse_outputs[node_key] = outputs[node_key]
            reuse_statuses[node_key] = STATUS_SUCCESS
        elif status == STATUS_SKIPPED:
            reuse_statuses[node_key] = STATUS_SKIPPED
    return reuse_outputs, reuse_statuses


def _require_rerun_start(dag: DagDefinition, previous: list[NodeRunRecord], from_node: str) -> None:
    """fromNodeId 必须是最近一次 attempt 的失败节点或其下游。"""

    max_attempt = max((row.attempt for row in previous), default=0)
    failed = {row.node_key for row in previous if row.attempt == max_attempt and row.status == STATUS_FAILED}
    if not failed or from_node in failed:
        return

    outgoing: dict[str, list[str]] = {}
    for edge in dag.edges:
        outgoing.setdefault(edge.source, []).append(edge.target)

    queue = list(failed)
    visited: set[str] = set()
    while queue:
        current = queue.pop(0)
        for nxt in outgoing.get(current, []):
            if nxt in visited:
                continue
            visited.add(nxt)
            if nxt == from_node:
                return
            queue.append(nxt)
    raise ApiError(70004, f"只能从失败节点或其下游重跑：{from_node}")


def _expired(saved_at: int, ttl_s: int) -> bool:
    if saved_at <= 0:
        return False
    return int(time.time() * 1000) - saved_at > ttl_s * 1000
