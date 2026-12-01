"""FastAPI 应用入口。

本地启动：
    .venv\\Scripts\\python.exe -m uvicorn agenthub_ai.main:app --host 127.0.0.1 --port 8000 --no-access-log
"""

from __future__ import annotations

import logging
from contextlib import asynccontextmanager
from typing import AsyncIterator

from fastapi import FastAPI

from agenthub_ai.api import (
    chat,
    eval as eval_api,
    health,
    mcp as mcp_api,
    memory,
    multimodal,
    prompts,
    rag,
    route,
    workflow,
)
from agenthub_ai.api.errors import register_exception_handlers
from agenthub_ai.api.middleware import TraceMiddleware
from agenthub_ai.eval.regression import RegressionScheduler
from agenthub_ai.infra.logging import configure_logging
from agenthub_ai.mcp.client import close_mcp_client
from agenthub_ai.routing.cache import close_route_cache, get_redis_cache
from agenthub_ai.settings import get_settings
from agenthub_ai.workflow.snapshot import close_snapshot_store

logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    settings = get_settings()
    logger.info(
        "agenthub_ai_start",
        extra={"event": "startup", "component": settings.app_name},
    )
    # 提前创建 Redis 客户端，避免首个 /route 请求承担导入与建连开销
    get_redis_cache()
    # 检索质量自动回归：默认关闭，开启且配置数据集后才会创建后台任务
    scheduler = RegressionScheduler(settings=settings)
    scheduler.start()
    yield
    await scheduler.stop()
    await close_route_cache()
    await close_snapshot_store()
    await close_mcp_client()
    logger.info("agenthub_ai_stop", extra={"event": "shutdown"})


def create_app() -> FastAPI:
    settings = get_settings()
    configure_logging(settings.log_level, settings.log_format)

    app = FastAPI(
        title="AgentHub 智能面",
        version=settings.version,
        description="内部接口服务，仅供 Java 控制面调用",
        lifespan=lifespan,
        docs_url="/docs" if settings.env != "prod" else None,
        redoc_url=None,
        openapi_url="/openapi.json" if settings.env != "prod" else None,
    )
    app.add_middleware(TraceMiddleware)
    register_exception_handlers(app)
    app.include_router(health.router)
    app.include_router(chat.router)
    app.include_router(route.router)
    app.include_router(memory.router)
    app.include_router(multimodal.router)
    app.include_router(eval_api.router)
    app.include_router(rag.router)
    app.include_router(mcp_api.router)
    app.include_router(workflow.router)
    app.include_router(prompts.router)
    return app


app = create_app()
