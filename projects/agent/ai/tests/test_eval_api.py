"""评测内部接口契约测试（docs/05 §13.7）。"""

from __future__ import annotations


def _payload() -> dict:
    return {
        "traceId": "trace-1",
        "userId": "user-1",
        "runId": "run-1",
        "datasetId": "ds-1",
        "name": "冒烟评测",
        "config": {
            "kbIds": ["kb-1"],
            "retrieval": {"denseTopK": 20, "sparseTopK": 20, "rerankTopK": 5, "rrfK": 60},
            "model": "deepseek-chat",
            "judgeModel": "deepseek-chat",
            "concurrency": 5,
            "seed": 42,
        },
    }


def test_create_run_requires_internal_token(client) -> None:
    response = client.post("/internal/v1/eval/runs", json=_payload())
    assert response.status_code == 503


def test_create_run_envelope(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import eval as eval_api

    async def fake_create(payload, **_: object) -> dict:
        assert payload.runConfig.concurrency == 5
        return {
            "runId": payload.runId,
            "datasetId": payload.datasetId,
            "status": "pending",
            "total": 3,
            "createdAt": 1761696000000,
        }

    monkeypatch.setattr(eval_api, "create_run", fake_create)
    response = client.post("/internal/v1/eval/runs", json=_payload(), headers=auth_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["code"] == 0
    assert body["data"]["runId"] == "run-1"
    assert body["data"]["total"] == 3


def test_create_run_missing_run_id_is_400(client, auth_headers) -> None:
    payload = _payload()
    payload.pop("runId")
    response = client.post("/internal/v1/eval/runs", json=payload, headers=auth_headers)
    assert response.status_code == 400


def test_get_run_detail(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import eval as eval_api

    async def fake_detail(run_id: str, **_: object) -> dict:
        return {
            "runId": run_id,
            "datasetId": "ds-1",
            "name": "冒烟评测",
            "status": "running",
            "progress": 42,
            "total": 100,
            "succeeded": 40,
            "failed": 2,
            "metrics": None,
            "errorMessage": None,
            "startedAt": 1761696000000,
            "finishedAt": None,
            "createdAt": 1761696000000,
        }

    monkeypatch.setattr(eval_api, "get_run_detail", fake_detail)
    response = client.get("/internal/v1/eval/runs/run-1", headers=auth_headers)
    assert response.status_code == 200
    assert response.json()["data"]["progress"] == 42


def test_cancel_terminal_returns_business_code(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import eval as eval_api
    from agenthub_ai.infra.errors import ApiError

    async def fake_cancel(run_id: str, **_: object) -> dict:
        raise ApiError(60004)

    monkeypatch.setattr(eval_api, "cancel_run", fake_cancel)
    response = client.post("/internal/v1/eval/runs/run-1/cancel", headers=auth_headers)
    assert response.status_code == 200
    assert response.json()["code"] == 60004


def test_retry_failed_envelope(client, auth_headers, monkeypatch) -> None:
    from agenthub_ai.api import eval as eval_api

    async def fake_retry(run_id: str, payload, **_: object) -> dict:
        assert payload.newRunId == "run-2"
        return {"newRunId": "run-2", "total": 2, "status": "pending"}

    monkeypatch.setattr(eval_api, "retry_failed", fake_retry)
    response = client.post(
        "/internal/v1/eval/runs/run-1/retry-failed",
        json={"traceId": "trace-1", "newRunId": "run-2"},
        headers=auth_headers,
    )
    assert response.status_code == 200
    assert response.json()["data"] == {"newRunId": "run-2", "total": 2, "status": "pending"}
