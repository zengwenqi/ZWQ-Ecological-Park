"""评测内部接口：发起、查询、取消与重跑失败（docs/05 §13.7 I-15~I-18）。"""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, Depends, Query

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.route import get_llm_client
from agenthub_ai.api.schemas import EvalRegressionRequest, EvalRunCreateRequest, EvalRetryFailedRequest
from agenthub_ai.eval.regression import create_regression_run, trend
from agenthub_ai.eval.runner import cancel_run, create_run, get_run_detail, retry_failed
from agenthub_ai.eval.store import EvalStore, MySqlEvalStore
from agenthub_ai.infra.db import get_database
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.settings import get_settings

router = APIRouter(prefix="/internal/v1/eval", tags=["internal"])
logger = logging.getLogger(__name__)


def get_eval_store() -> EvalStore:
    """每次请求构造轻量对象，底层连接按操作创建。"""

    return MySqlEvalStore(get_database())


@router.post("/runs", dependencies=[Depends(require_internal_token)])
async def eval_create_run(payload: EvalRunCreateRequest) -> dict[str, Any]:
    data = await create_run(
        payload,
        store=get_eval_store(),
        client=get_llm_client(),
        settings=get_settings(),
    )
    return build_envelope(data=data)


@router.get("/runs/{run_id}", dependencies=[Depends(require_internal_token)])
async def eval_get_run(run_id: str) -> dict[str, Any]:
    data = await get_run_detail(run_id, store=get_eval_store())
    return build_envelope(data=data)


@router.post("/runs/{run_id}/cancel", dependencies=[Depends(require_internal_token)])
async def eval_cancel_run(run_id: str) -> dict[str, Any]:
    data = await cancel_run(run_id, store=get_eval_store())
    return build_envelope(data=data)


@router.post("/runs/{run_id}/retry-failed", dependencies=[Depends(require_internal_token)])
async def eval_retry_failed(
    run_id: str,
    payload: EvalRetryFailedRequest,
) -> dict[str, Any]:
    data = await retry_failed(
        run_id,
        payload,
        store=get_eval_store(),
        client=get_llm_client(),
        settings=get_settings(),
    )
    return build_envelope(data=data)


@router.post("/regression/runs", dependencies=[Depends(require_internal_token)])
async def eval_create_regression(payload: EvalRegressionRequest) -> dict[str, Any]:
    """发起一次检索质量回归；仅走检索口径，不触发生成与 judge。"""

    data = await create_regression_run(
        payload,
        store=get_eval_store(),
        client=get_llm_client(),
        settings=get_settings(),
    )
    return build_envelope(data=data)


@router.get("/regression/runs/{run_id}", dependencies=[Depends(require_internal_token)])
async def eval_regression_detail(run_id: str) -> dict[str, Any]:
    data = await get_run_detail(run_id, store=get_eval_store())
    return build_envelope(data=data)


@router.get("/regression/trend", dependencies=[Depends(require_internal_token)])
async def eval_regression_trend(
    dataset_id: str = Query(alias="datasetId", min_length=1, max_length=64),
    limit: int = Query(default=10, ge=1, le=100),
) -> dict[str, Any]:
    items = await trend(store=get_eval_store(), dataset_id=dataset_id, limit=limit)
    return build_envelope(data={"items": items})
