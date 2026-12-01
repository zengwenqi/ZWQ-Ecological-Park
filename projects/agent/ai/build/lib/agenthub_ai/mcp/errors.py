"""MCP 业务错误：错误码与 docs/05 §14 工具段保持一致。"""

from __future__ import annotations


class McpError(Exception):
    """MCP 调用失败；code 直接映射到接口与事件错误码。"""

    def __init__(self, code: int, message: str, *, data: object | None = None) -> None:
        self.code = code
        self.message = message
        self.data = data
        super().__init__(message)


TOOL_TIMEOUT = 40001
TOOL_UNAUTHORIZED = 40002
TOOL_URL_UNSAFE = 40003
TOOL_ARGS_INVALID = 40004
MCP_UNAVAILABLE = 40005
TOOL_NOT_FOUND = 40006
TOOL_CALL_LIMIT = 40007
TOOL_EXEC_FAILED = 40008
MCP_CONFIG_INVALID = 40009
