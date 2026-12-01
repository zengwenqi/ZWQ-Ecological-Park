"""MCP 服务与工具的进程内视图（Java 注册表在 Python 侧的只读投影）。"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


@dataclass(slots=True)
class ToolSpec:
    server_id: str
    server_slug: str
    name: str
    description: str
    input_schema: dict[str, Any]

    @property
    def public_name(self) -> str:
        from agenthub_ai.mcp.schema import public_tool_name

        return public_tool_name(self.server_slug, self.name)

    @property
    def model_name(self) -> str:
        """传给模型的函数名；事件与落库仍用 `public_name`。"""

        from agenthub_ai.mcp.schema import model_tool_name

        return model_tool_name(self.server_slug, self.name)

    def to_openai(self) -> dict[str, Any]:
        return {
            "type": "function",
            "function": {
                "name": self.model_name,
                "description": self.description,
                "parameters": self.input_schema,
            },
        }


@dataclass(slots=True)
class ServerSpec:
    id: str
    name: str
    slug: str
    transport: str
    command: str = ""
    args: list[str] = field(default_factory=list)
    env: dict[str, str] = field(default_factory=dict)
    url: str = ""
    headers: dict[str, str] = field(default_factory=dict)
    timeout_ms: int = 10000
    health_status: str = "unknown"
    enabled: bool = True
    tools: list[ToolSpec] = field(default_factory=list)

    def tool(self, name: str) -> ToolSpec | None:
        lowered = (name or "").lower()
        for spec in self.tools:
            if spec.name.lower() == lowered or spec.public_name == lowered:
                return spec
        return None
