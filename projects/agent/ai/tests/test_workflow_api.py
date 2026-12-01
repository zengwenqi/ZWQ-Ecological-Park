"""工作流内部接口契约测试（docs/05 §13.8，I-19 / I-20 / I-21）。"""

from __future__ import annotations


def _run_payload() -> dict:
    return {
        "traceId": "trace-1",
        "runId": "run-1",
        "workflowId": "wf-1",
        "workflowVersion": 1,
        "userId": "user-1",
        "inputs": {"topic": "差旅报销"},
    }


def test_run_requires_internal_token(client) -> None:
    response = client.post("/internal/v1/workflows/run", json=_run_payload())
    assert response.status_code == 503


def test_run_version_mismatch_returns_business_code(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import workflow as workflow_api
    from agenthub_ai.infra.errors import ApiError

    async def fake_prepare(payload, **_: object):
        raise ApiError(70013, "工作流定义版本不一致：期望 1，实际 2")

    monkeypatch.setattr(workflow_api, "prepare_run", fake_prepare)
    response = client.post("/internal/v1/workflows/run", json=_run_payload(), headers=auth_headers)
    assert response.status_code == 200
    assert response.json()["code"] == 70013


def test_run_missing_required_field_is_400(client, auth_headers) -> None:
    payload = _run_payload()
    payload.pop("workflowId")
    response = client.post("/internal/v1/workflows/run", json=payload, headers=auth_headers)
    assert response.status_code == 400


def test_rerun_snapshot_expired_returns_business_code(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import workflow as workflow_api
    from agenthub_ai.infra.errors import ApiError

    async def fake_prepare(run_id: str, payload, **_: object):
        raise ApiError(70009)

    monkeypatch.setattr(workflow_api, "prepare_rerun", fake_prepare)
    response = client.post(
        "/internal/v1/workflows/runs/run-1/rerun",
        json={"traceId": "trace-1", "fromNodeId": "n2", "userId": "user-1"},
        headers=auth_headers,
    )
    assert response.status_code == 200
    assert response.json()["code"] == 70009


def test_rerun_requires_internal_token(client) -> None:
    response = client.post(
        "/internal/v1/workflows/runs/run-1/rerun",
        json={"fromNodeId": "n2"},
    )
    assert response.status_code == 503


def test_get_run_detail_envelope(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import workflow as workflow_api

    async def fake_detail(run_id: str, **_: object) -> dict:
        return {
            "runId": run_id,
            "workflowId": "wf-1",
            "workflowVersion": 1,
            "status": "failed",
            "inputs": {"topic": "差旅报销"},
            "outputs": {"n1": {"text": "ok"}},
            "errorCode": "70001",
            "errorMessage": "节点执行失败",
            "durationMs": 123,
            "startedAt": 1761696000000,
            "finishedAt": 1761696000123,
        }

    monkeypatch.setattr(workflow_api, "get_run_detail", fake_detail)
    response = client.get("/internal/v1/workflows/runs/run-1", headers=auth_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["code"] == 0
    assert body["data"]["status"] == "failed"
    assert body["data"]["errorCode"] == "70001"


def test_get_run_detail_not_found(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import workflow as workflow_api
    from agenthub_ai.infra.errors import ApiError

    async def fake_detail(run_id: str, **_: object) -> dict:
        raise ApiError(70006)

    monkeypatch.setattr(workflow_api, "get_run_detail", fake_detail)
    response = client.get("/internal/v1/workflows/runs/missing", headers=auth_headers)
    assert response.status_code == 200
    assert response.json()["code"] == 70006


def test_get_run_detail_requires_internal_token(client) -> None:
    response = client.get("/internal/v1/workflows/runs/run-1")
    assert response.status_code == 503
