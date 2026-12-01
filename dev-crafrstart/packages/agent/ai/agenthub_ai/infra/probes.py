"""依赖探测：仅做 TCP 连通性与耗时，不触发计费接口（docs/05 §13.10）。"""

from __future__ import annotations

import asyncio
import time
from contextlib import suppress


async def tcp_probe(host: str, port: int, timeout_s: float) -> tuple[str, int, str | None]:
    """返回 (status, latency_ms, message)，status 取 up/down。"""

    started = time.perf_counter()
    try:
        _, writer = await asyncio.wait_for(asyncio.open_connection(host, port), timeout=timeout_s)
    except asyncio.TimeoutError:
        return "down", int((time.perf_counter() - started) * 1000), "connect timeout"
    except ConnectionRefusedError:
        return "down", int((time.perf_counter() - started) * 1000), "connection refused"
    except OSError:
        return "down", int((time.perf_counter() - started) * 1000), "connect failed"
    latency = int((time.perf_counter() - started) * 1000)
    writer.close()
    with suppress(Exception):
        await writer.wait_closed()
    return "up", latency, None
