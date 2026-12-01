"""工作流内部接口：I-19 运行、I-20 详情、I-21 重跑（docs/05 §13.8）。"""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from fastapi import APIRouter, Depends
from fastapi.responses import StreamingResponse

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.route import get_llm_client
from agenthub_ai.api.schemas import WorkflowRerunRequest, WorkflowRunRequest
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.settings import get_settings
from agenthub_ai.workflow.engine import WorkflowEngine
from agenthub_ai.workflow.service import (
    PreparedRun,
    get_run_detail,
    prepare_rerun,
    prepare_run,
)
from agenthub_ai.workflow.snapshot import get_snapshot_store
from agenthub_ai.workflow.store import get_workflow_store

router = APIRouter(prefix="/internal/v1/workflows", tags=["internal"])
logger = logging.getLogger(__name__)


@router.post(
    "/run",
    dependencies=[Depends(require_internal_token)],
    response_class=StreamingResponse,
)
async def workflow_run(payload: WorkflowRunRequest) -> StreamingResponse:
    settings = get_settings()
    store = get_workflow_store()
    snapshots = get_snapshot_store()
    logger.info(
        "workflow_run_start",
        extra={
            "event": "workflow_run_start",
            "runId": payload.runId,
            "workflowId": payload.workflowId,
            "userId": payload.userId,
            "workflowVersion": payload.workflowVersion,
            "inputKeys": sorted(payload.inputs.keys()),
            "resumeFromNodeId": payload.resumeFromNodeId,
        },
    )
    prepared = await prepare_run(payload, store=store, snapshots=snapshots, settings=settings)
    return _start_stream(prepared, store=store, snapshots=snapshots)


@router.get("/runs/{run_id}", dependencies=[Depends(require_internal_token)])
async def workflow_run_detail(run_id: str) -> dict[str, Any]:
    data = await get_run_detail(run_id, store=get_workflow_store())
    return build_envelope(data=data)


@router.post(
    "/runs/{run_id}/rerun",
    dependencies=[Depends(require_internal_token)],
    response_class=StreamingResponse,
)
async def workflow_rerun(run_id: str, payload: WorkflowRerunRequest) -> StreamingResponse:
    settings = get_settings()
    store = get_workflow_store()
    snapshots = get_snapshot_store()
    logger.info(
        "workflow_rerun_start",
        extra={
            "event": "workflow_rerun_start",
            "runId": run_id,
            "fromNodeId": payload.fromNodeId,
            "resumeFromNodeId": payload.resumeFromNodeId,
        },
    )
    prepared = await prepare_rerun(run_id, payload, store=store, snapshots=snapshots, settings=settings)
    return _start_stream(prepared, store=store, snapshots=snapshots)


def _start_stream(prepared: PreparedRun, *, store: Any, snapshots: Any) -> StreamingResponse:
    settings = get_settings()
    sink = EventSink(heartbeat_interval_s=settings.heartbeat_interval_s)
    engine = WorkflowEngine(
        sink=sink,
        settings=settings,
        store=store,
        snapshots=snapshots,
        client=get_llm_client(),
        run_id=prepared.run_id,
        workflow_id=prepared.workflow_id,
        workflow_version=prepared.workflow_version,
        trace_id=prepared.trace_id,
        inputs=prepared.inputs,
        attempt=prepared.attempt,
        start_index=prepared.start_index,
        reuse_outputs=prepared.reuse_outputs,
        reuse_statuses=prepared.reuse_statuses,
    )
    producer = asyncio.create_task(engine.execute(prepared.dag))
    logger.info(
        "workflow_producer_started",
        extra={
            "event": "workflow_producer_started",
            "runId": prepared.run_id,
            "attempt": prepared.attempt,
            "startIndex": prepared.start_index,
        },
    )

    async def frames():
        try:
            async for frame in sink.stream():
                yield frame
        except asyncio.CancelledError:
            logger.info(
                "workflow_stream_client_cancelled",
                extra={
                    "event": "workflow_stream_client_cancelled",
                    "runId": prepared.run_id,
                    "emittedEvents": sink.emitted,
                },
            )
            raise
        finally:
            producer.cancel()
            try:
                await producer
            except asyncio.CancelledError:
                pass
            except Exception:
                logger.exception(
                    "workflow_producer_failed",
                    extra={"event": "workflow_producer_failed", "runId": prepared.run_id},
                )
            logger.info(
                "workflow_stream_closed",
                extra={
                    "event": "workflow_stream_closed",
                    "runId": prepared.run_id,
                    "emittedEvents": sink.emitted,
                },
            )

    return StreamingResponse(
        frames(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )
