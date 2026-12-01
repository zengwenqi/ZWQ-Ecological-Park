"""内部接口依赖：令牌与 traceId。"""

from __future__ import annotations

import secrets
from typing import Annotated

from fastapi import Header

from agenthub_ai.infra.errors import ApiError
from agenthub_ai.settings import get_settings


async def require_internal_token(
    x_internal_token: Annotated[str | None, Header(alias="X-Internal-Token")] = None,
) -> None:
    """常量时间比较内部令牌，失败返回 90008（docs/05 §13.0）。"""

    expected = get_settings().internal_token
    provided = x_internal_token or ""
    if not secrets.compare_digest(provided.encode("utf-8"), expected.encode("utf-8")):
        raise ApiError(90008)
