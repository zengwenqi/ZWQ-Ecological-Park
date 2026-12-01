"""MCP 工具命名、Schema 裁剪与参数校验（docs/04 §9.3）。"""

from __future__ import annotations

import pytest

from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.schema import (
    arguments_size,
    ensure_arguments,
    model_tool_name,
    public_tool_name,
    sanitize_schema,
    split_public_tool_name,
    validate_arguments,
)


def test_public_tool_name_lowercases_and_sanitizes():
    assert public_tool_name("Weather API", "Get Current") == "weather_api.get_current"


def test_model_tool_name_replaces_dot_for_openai_compatibility():
    # OpenAI 兼容接口的 function.name 只允许 [a-zA-Z0-9_-]
    assert model_tool_name("weather", "get_weather") == "weather_get_weather"
    assert model_tool_name("Weather API", "Get Current") == "weather_api_get_current"


def test_public_tool_name_truncates_to_64_chars():
    name = public_tool_name("slug", "x" * 100)

    assert len(name) == 64
    assert name.startswith("slug.")


def test_split_public_tool_name_rejects_missing_separator():
    with pytest.raises(McpError) as exc:
        split_public_tool_name("weather")

    assert exc.value.code == 40006


def test_sanitize_schema_degrades_composition_and_limits_props():
    schema = {
        "type": "object",
        "oneOf": [{"type": "string"}, {"type": "number"}],
        "properties": {f"p{index}": {"type": "string"} for index in range(40)},
        "required": ["p0", "missing"],
    }

    sanitized = sanitize_schema(schema, max_depth=5, max_props=3, max_enum=5)

    assert sanitized["type"] == "object"
    assert sanitized["properties"] == {}
    assert sanitized.get("description")


def test_sanitize_schema_limits_enum_and_depth():
    schema = {
        "type": "object",
        "properties": {
            "mode": {"type": "string", "enum": [f"v{index}" for index in range(30)]},
            "nested": {
                "type": "object",
                "description": "第一层",
                "properties": {
                    "deep": {
                        "type": "object",
                        "properties": {"value": {"type": "string"}},
                    }
                },
            },
        },
        "required": ["mode", "unknown"],
    }

    sanitized = sanitize_schema(schema, max_depth=2, max_props=10, max_enum=5)

    assert sanitized["properties"]["mode"]["enum"] == ["v0", "v1", "v2", "v3", "v4"]
    assert "枚举已截断" in sanitized["properties"]["mode"]["description"]
    assert sanitized["properties"]["nested"]["description"] == "第一层"
    assert sanitized["properties"]["nested"]["properties"]["deep"] == {"type": "object"}
    assert sanitized["required"] == ["mode"]


def test_validate_arguments_reports_required_type_and_enum_errors():
    schema = {
        "type": "object",
        "properties": {
            "city": {"type": "string"},
            "days": {"type": "integer", "minimum": 1},
            "unit": {"type": "string", "enum": ["c", "f"]},
        },
        "required": ["city", "days"],
        "additionalProperties": False,
    }

    errors = validate_arguments(schema, {"days": "two", "unit": "k", "extra": 1})

    assert "缺少必填参数 arguments.city" in errors
    assert "参数 arguments.days 类型应为 integer" in errors
    assert "参数 arguments.unit 取值不在枚举范围" in errors
    assert "未知参数 arguments.extra" in errors


def test_validate_arguments_checks_nested_arrays_and_length():
    schema = {
        "type": "object",
        "properties": {
            "tags": {
                "type": "array",
                "items": {"type": "string", "maxLength": 3},
            }
        },
    }

    errors = validate_arguments(schema, {"tags": ["ok", "toolong"]})

    assert errors == ["参数 arguments.tags[1] 长度大于 3"]


def test_ensure_arguments_raises_40004():
    schema = {"type": "object", "required": ["city"], "properties": {"city": {"type": "string"}}}

    with pytest.raises(McpError) as exc:
        ensure_arguments(schema, {})

    assert exc.value.code == 40004
    assert "city" in exc.value.message


def test_arguments_size_uses_utf8_bytes():
    assert arguments_size({"city": "北京"}) == len('{"city":"北京"}'.encode("utf-8"))
