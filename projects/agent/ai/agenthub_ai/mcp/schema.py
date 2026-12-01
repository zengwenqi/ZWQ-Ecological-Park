"""工具命名与 JSON Schema 处理（docs/04 §9.3）。

远端 MCP 服务的 Schema 不可全信：注入模型前必须裁剪深度、属性数与枚举长度，
并降级 `oneOf/anyOf`，避免模型解析失败；执行前按同一份 Schema 校验参数。
"""

from __future__ import annotations

import json
import re
from typing import Any

from agenthub_ai.mcp.errors import McpError, TOOL_ARGS_INVALID, TOOL_NOT_FOUND

_NAME_MAX = 64
_INVALID_CHARS = re.compile(r"[^a-z0-9_.-]")
_MODEL_INVALID_CHARS = re.compile(r"[^a-zA-Z0-9_-]")
_JSON_TYPES = {"string", "number", "integer", "boolean", "array", "object", "null"}


def public_tool_name(slug: str, tool_name: str) -> str:
    """`{slug}.{tool}` 小写化，非法字符替换为下划线，总长不超过 64。"""

    raw = f"{(slug or '').strip()}.{(tool_name or '').strip()}".lower()
    cleaned = _INVALID_CHARS.sub("_", raw).strip("._")
    return cleaned[:_NAME_MAX]


def model_tool_name(slug: str, tool_name: str) -> str:
    """模型侧函数名：OpenAI 兼容接口只允许 `[a-zA-Z0-9_-]`，点号替换为下划线。"""

    raw = f"{(slug or '').strip()}_{(tool_name or '').strip()}".lower()
    return _MODEL_INVALID_CHARS.sub("_", raw).strip("_")[:_NAME_MAX]


def split_public_tool_name(name: str) -> tuple[str, str]:
    """拆出服务 slug 与工具名；不含分隔符时按不在工具市场处理。"""

    value = (name or "").strip()
    if "." not in value:
        raise McpError(TOOL_NOT_FOUND, f"工具名不合法: {value}")
    slug, tool = value.split(".", 1)
    if not slug or not tool:
        raise McpError(TOOL_NOT_FOUND, f"工具名不合法: {value}")
    return slug.lower(), tool


def sanitize_schema(
    schema: Any,
    *,
    max_depth: int = 5,
    max_props: int = 30,
    max_enum: int = 20,
    description_max_chars: int = 512,
) -> dict[str, Any]:
    """裁剪为模型可稳定解析的 JSON Schema 子集。"""

    if not isinstance(schema, dict) or not schema:
        return {"type": "object", "properties": {}}
    result = _sanitize_node(
        schema,
        depth=0,
        max_depth=max_depth,
        max_props=max_props,
        max_enum=max_enum,
        description_max_chars=description_max_chars,
    )
    if result.get("type") != "object" and "properties" not in result:
        result = {"type": "object", "properties": {}, "description": result.get("description", "")}
    result.setdefault("type", "object")
    result.setdefault("properties", {})
    return result


def _sanitize_node(
    node: Any,
    *,
    depth: int,
    max_depth: int,
    max_props: int,
    max_enum: int,
    description_max_chars: int,
) -> dict[str, Any]:
    if not isinstance(node, dict):
        return {}
    description = _clean_text(node.get("description"), description_max_chars)
    if "oneOf" in node or "anyOf" in node:
        return {"type": "object", "description": description or "组合类型已降级", "properties": {}}
    if depth >= max_depth:
        node_type = node.get("type") if node.get("type") in _JSON_TYPES else "object"
        out = {"type": node_type}
        if description:
            out["description"] = description
        return out

    out: dict[str, Any] = {}
    node_type = node.get("type")
    if node_type in _JSON_TYPES:
        out["type"] = node_type
    elif "properties" in node:
        out["type"] = "object"
    if description:
        out["description"] = description

    enum = node.get("enum")
    if isinstance(enum, list) and enum:
        truncated = len(enum) > max_enum
        out["enum"] = enum[:max_enum]
        if truncated:
            out["description"] = (out.get("description", "") + "（枚举已截断）").strip()

    for key in ("default", "format", "minimum", "maximum", "minLength", "maxLength"):
        if key in node and isinstance(node[key], (str, int, float, bool)):
            out[key] = node[key]
    if isinstance(node.get("additionalProperties"), bool):
        out["additionalProperties"] = node["additionalProperties"]

    if node_type == "array" or "items" in node:
        out["items"] = _sanitize_node(
            node.get("items") or {},
            depth=depth + 1,
            max_depth=max_depth,
            max_props=max_props,
            max_enum=max_enum,
            description_max_chars=description_max_chars,
        )

    properties = node.get("properties")
    if isinstance(properties, dict):
        kept: dict[str, Any] = {}
        for index, (name, child) in enumerate(properties.items()):
            if index >= max_props:
                break
            kept[str(name)] = _sanitize_node(
                child,
                depth=depth + 1,
                max_depth=max_depth,
                max_props=max_props,
                max_enum=max_enum,
                description_max_chars=description_max_chars,
            )
        out["properties"] = kept
        required = node.get("required")
        if isinstance(required, list):
            out["required"] = [str(item) for item in required if str(item) in kept]
    return out


def _clean_text(value: Any, limit: int) -> str:
    if not isinstance(value, str):
        return ""
    return " ".join(value.split())[:limit]


def validate_arguments(schema: Any, arguments: Any) -> list[str]:
    """按 JSON Schema 子集校验参数，返回错误列表（空表示通过）。"""

    if not isinstance(arguments, dict):
        return ["arguments 必须是对象"]
    if not isinstance(schema, dict):
        return []
    errors: list[str] = []
    _check_object(schema, arguments, path="arguments", depth=0, errors=errors)
    return errors


def ensure_arguments(schema: Any, arguments: Any) -> None:
    """校验失败抛 40004，消息可直接回填给模型。"""

    errors = validate_arguments(schema, arguments)
    if errors:
        raise McpError(TOOL_ARGS_INVALID, "；".join(errors[:3]))


def arguments_size(arguments: Any) -> int:
    return len(_dump(arguments).encode("utf-8"))


def _check_object(
    schema: dict[str, Any],
    value: dict[str, Any],
    *,
    path: str,
    depth: int,
    errors: list[str],
) -> None:
    if depth > 5:
        return
    properties = schema.get("properties") if isinstance(schema.get("properties"), dict) else {}
    required = schema.get("required") if isinstance(schema.get("required"), list) else []
    for name in required:
        if name not in value:
            errors.append(f"缺少必填参数 {path}.{name}")

    additional = schema.get("additionalProperties")
    for name, item in value.items():
        if name not in properties:
            if additional is False:
                errors.append(f"未知参数 {path}.{name}")
            continue
        _check_value(
            properties[name] if isinstance(properties[name], dict) else {},
            item,
            path=f"{path}.{name}",
            depth=depth + 1,
            errors=errors,
        )


def _check_value(
    schema: dict[str, Any],
    value: Any,
    *,
    path: str,
    depth: int,
    errors: list[str],
) -> None:
    if depth > 6:
        return
    expected = schema.get("type")
    if isinstance(expected, str) and not _type_matches(expected, value):
        errors.append(f"参数 {path} 类型应为 {expected}")
        return
    enum = schema.get("enum")
    if isinstance(enum, list) and enum and value not in enum:
        errors.append(f"参数 {path} 取值不在枚举范围")
    if isinstance(value, str):
        min_length = schema.get("minLength")
        max_length = schema.get("maxLength")
        if isinstance(min_length, int) and len(value) < min_length:
            errors.append(f"参数 {path} 长度小于 {min_length}")
        if isinstance(max_length, int) and len(value) > max_length:
            errors.append(f"参数 {path} 长度大于 {max_length}")
    if isinstance(value, dict) and (schema.get("type") == "object" or "properties" in schema):
        _check_object(schema, value, path=path, depth=depth + 1, errors=errors)
    if isinstance(value, list) and isinstance(schema.get("items"), dict):
        for index, item in enumerate(value[:20]):
            _check_value(
                schema["items"],
                item,
                path=f"{path}[{index}]",
                depth=depth + 1,
                errors=errors,
            )


def _type_matches(expected: str, value: Any) -> bool:
    if expected == "string":
        return isinstance(value, str)
    if expected == "boolean":
        return isinstance(value, bool)
    if expected == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if expected == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if expected == "array":
        return isinstance(value, list)
    if expected == "object":
        return isinstance(value, dict)
    if expected == "null":
        return value is None
    return True


def _dump(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), default=str)
