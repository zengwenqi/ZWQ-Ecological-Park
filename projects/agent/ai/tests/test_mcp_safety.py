"""MCP 结果裁剪、摘要、脱敏与 SSRF 校验（docs/04 §9.7、§9.8）。"""

from __future__ import annotations

import json

import pytest

from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.safety import (
    assert_safe_url,
    build_summary,
    clip_arguments,
    extract_text,
    mask_secrets,
    scan_url_arguments,
    truncate_result,
)


def test_truncate_result_marks_dict_and_keeps_budget():
    result = {"items": ["x" * 200 for _ in range(50)], "total": 50}

    clipped, truncated = truncate_result(result, 1024)

    assert truncated is True
    assert clipped["_truncated"] is True
    assert len(json.dumps(clipped, ensure_ascii=False).encode("utf-8")) <= 1024


def test_truncate_result_passes_through_small_values():
    result = {"ok": True}

    clipped, truncated = truncate_result(result, 1024)

    assert clipped == result
    assert truncated is False


def test_truncate_result_wraps_list():
    clipped, truncated = truncate_result([("a" * 20) for _ in range(100)], 512)

    assert truncated is True
    assert clipped["_truncated"] is True
    assert clipped["_total"] == 100


def test_extract_text_flattens_mcp_content():
    result = {
        "content": [
            {"type": "text", "text": "第一行"},
            {"type": "image", "data": "..."},
            {"type": "text", "text": "第二行"},
        ]
    }

    assert extract_text(result) == "第一行\n第二行"


def test_build_summary_prefers_scalar_fields():
    result = {"content": [{"type": "text", "text": '{"city":"北京","temp":25}'}]}

    summary = build_summary(result)

    assert summary == "city=北京 temp=25"


def test_mask_secrets_recurses_and_hides_values():
    masked = mask_secrets(
        {"API_KEY": "abc", "headers": {"Authorization": "Bearer x", "X-Trace": "t"}}
    )

    assert masked == {"API_KEY": "****", "headers": {"Authorization": "****", "X-Trace": "t"}}


def test_clip_arguments_degrades_when_over_2kb():
    arguments = {"payload": "y" * 4096}

    clipped = clip_arguments(arguments)

    assert clipped["_truncated"] is True
    assert "preview" in clipped


def test_assert_safe_url_rejects_private_and_bad_scheme():
    with pytest.raises(McpError) as private:
        assert_safe_url("http://10.0.0.8/tool")
    assert private.value.code == 40003

    with pytest.raises(McpError) as scheme:
        assert_safe_url("ftp://example.com/tool")
    assert scheme.value.code == 40003

    with pytest.raises(McpError):
        assert_safe_url("http://127.0.0.1/tool", allow_loopback=False)


def test_assert_safe_url_allows_loopback_and_public_hosts():
    assert_safe_url("http://127.0.0.1:9006/mcp")
    assert_safe_url("https://mcp.example.com/tools")


def test_scan_url_arguments_checks_nested_values():
    with pytest.raises(McpError):
        scan_url_arguments({"urls": ["https://ok.example.com", "http://192.168.1.10/x"]})

    scan_url_arguments({"url": "https://ok.example.com", "text": "不是链接"})
