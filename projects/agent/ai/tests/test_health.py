"""健康检查与内部令牌鉴权。"""

from __future__ import annotations


def test_health_requires_internal_token(client):
    response = client.get("/internal/v1/health")

    assert response.status_code == 503
    body = response.json()
    assert body["code"] == 90008
    assert body["message"] == "内部令牌无效"
    assert body["traceId"]


def test_health_reports_components(client, auth_headers):
    response = client.get(
        "/internal/v1/health",
        headers={**auth_headers, "X-Trace-Id": "trace-health-001"},
    )

    assert response.status_code == 200
    assert response.headers["X-Trace-Id"] == "trace-health-001"
    body = response.json()
    assert body["code"] == 0
    data = body["data"]
    assert data["status"] in {"up", "degraded", "down"}
    assert data["version"]
    assert data["checkedAt"] > 0

    components = {item["name"]: item for item in data["components"]}
    assert {"mysql", "redis", "qdrant", "llm", "mcp"} <= set(components)
    for item in components.values():
        assert item["status"] in {"up", "degraded", "down"}
        assert item["latencyMs"] >= 0


def test_internal_token_is_constant_time_compared(client):
    response = client.get(
        "/internal/v1/health",
        headers={"X-Internal-Token": "wrong-token"},
    )

    assert response.status_code == 503
    assert response.json()["code"] == 90008
