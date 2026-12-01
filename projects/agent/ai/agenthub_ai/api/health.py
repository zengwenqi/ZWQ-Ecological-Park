"""健康检查：I-22（docs/05 §13.10）。"""

from __future__ import annotations

import asyncio
import time
from typing import Any

from fastapi import APIRouter, Depends

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.infra.errors import build_envelope
from agenthub_ai.infra.probes import tcp_probe
from agenthub_ai.settings import ProbeTarget, Settings, get_settings

router = APIRouter(
    prefix="/internal/v1",
    tags=["internal"],
    dependencies=[Depends(require_internal_token)],
)


async def _check(name: str, target: ProbeTarget, timeout_s: float) -> tuple[dict[str, Any], ProbeTarget]:
    if not target.enabled:
        # 未接入的组件按 degraded 上报，避免把 P0 骨架误标为完全可用
        return (
            {"name": name, "status": "degraded", "latencyMs": 0, "message": "未接入"},
            target,
        )
    status, latency_ms, message = await tcp_probe(target.host, target.port, timeout_s)
    item: dict[str, Any] = {"name": name, "status": status, "latencyMs": latency_ms}
    if message:
        item["message"] = message
    return item, target


@router.get("/health")
async def health(settings: Settings = Depends(get_settings)) -> dict[str, Any]:
    timeout_s = settings.health.probe_timeout_ms / 1000
    results = await asyncio.gather(
        *(_check(name, target, timeout_s) for name, target in settings.health.components.items())
    )
    components = [item for item, _ in results]

    if any(item["status"] == "down" and target.critical for item, target in results):
        status = "down"
    elif all(item["status"] == "up" for item in components):
        status = "up"
    else:
        status = "degraded"

    return build_envelope(
        data={
            "status": status,
            "version": settings.version,
            "checkedAt": int(time.time() * 1000),
            "components": components,
        }
    )
