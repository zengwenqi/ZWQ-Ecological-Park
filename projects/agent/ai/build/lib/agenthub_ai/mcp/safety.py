"""MCP 结果裁剪、摘要、脱敏与 SSRF 校验（docs/04 §9.7、§9.8）。"""

from __future__ import annotations

import ipaddress
import json
from typing import Any
from urllib.parse import urlparse

from agenthub_ai.mcp.errors import McpError, TOOL_URL_UNSAFE

_SENSITIVE_HINTS = ("key", "token", "secret", "password", "passwd", "authorization", "cookie")
_MAX_ARGUMENT_EVENT_BYTES = 2048


def _dump(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), default=str)


def _size(value: Any) -> int:
    return len(_dump(value).encode("utf-8"))


def truncate_result(result: Any, max_bytes: int) -> tuple[Any, bool]:
    """按 4KB / 32KB 预算裁剪；返回裁剪后的值与是否发生截断。"""

    if _size(result) <= max_bytes:
        return result, False
    if isinstance(result, dict):
        clipped = _shrink(result, max_bytes - 32)
        if not isinstance(clipped, dict):
            clipped = {"value": clipped}
        clipped = dict(clipped)
        clipped["_truncated"] = True
        return _guarantee(clipped, result, max_bytes), True
    if isinstance(result, list):
        clipped = {
            "items": _shrink(result, max_bytes - 64),
            "_total": len(result),
            "_truncated": True,
        }
        return _guarantee(clipped, result, max_bytes), True
    text = result if isinstance(result, str) else _dump(result)
    return _cut_text(text, max(16, max_bytes - 16)) + "…（已截断）", True


def _shrink(value: Any, budget: int) -> Any:
    if _size(value) <= budget:
        return value
    if isinstance(value, str):
        return _cut_text(value, max(16, budget - 2))
    if isinstance(value, list):
        kept: list[Any] = []
        for item in value:
            if _size(kept + [item]) > budget:
                break
            kept.append(item)
        if not kept and value:
            kept = [_shrink(value[0], max(16, budget - 4))]
        return kept
    if isinstance(value, dict):
        kept: dict[str, Any] = {}
        for key, item in value.items():
            candidate = {**kept, key: item}
            if _size(candidate) <= budget:
                kept = candidate
                continue
            remaining = budget - _size(kept) - len(str(key)) - 8
            kept[key] = _shrink(item, max(16, remaining))
        return kept
    return value


def _guarantee(clipped: Any, original: Any, max_bytes: int) -> Any:
    if _size(clipped) <= max_bytes:
        return clipped
    preview = _cut_text(_dump(original), max(16, max_bytes // 2))
    return {"_truncated": True, "preview": preview}


def _cut_text(text: str, limit: int) -> str:
    encoded = text.encode("utf-8")
    if len(encoded) <= limit:
        return text
    return encoded[:limit].decode("utf-8", "ignore")


def extract_text(result: Any) -> str:
    """把 MCP `tools/call` 的 content 结构压平成文本。"""

    if isinstance(result, dict):
        content = result.get("content")
        if isinstance(content, list):
            parts = [
                str(item.get("text"))
                for item in content
                if isinstance(item, dict) and item.get("type") in (None, "text") and item.get("text")
            ]
            if parts:
                return "\n".join(parts)
        structured = result.get("structuredContent")
        if structured is not None:
            return _dump(structured)
    if isinstance(result, str):
        return result
    return _dump(result)


def build_summary(result: Any, max_chars: int = 500) -> str:
    """生成 tool_result.summary：短、可读、不含密钥。"""

    text = extract_text(result)
    try:
        parsed = json.loads(text)
    except (json.JSONDecodeError, TypeError):
        parsed = None
    if isinstance(parsed, dict):
        parts = [f"{key}={value}" for key, value in parsed.items() if _is_scalar(value)]
        if parts:
            text = " ".join(parts)
    elif isinstance(parsed, list):
        parts = [_dump(item) if not isinstance(item, str) else item for item in parsed[:3]]
        if parts:
            text = " ".join(parts)
    collapsed = " ".join(text.split())
    return collapsed[:max_chars]


def _is_scalar(value: Any) -> bool:
    return isinstance(value, (str, int, float, bool)) or value is None


def mask_secrets(mapping: Any) -> Any:
    """递归掩码 env/headers 等敏感配置，仅供日志与事件使用。"""

    if isinstance(mapping, dict):
        masked: dict[str, Any] = {}
        for key, value in mapping.items():
            lowered = str(key).lower()
            if any(hint in lowered for hint in _SENSITIVE_HINTS):
                masked[str(key)] = "****"
            else:
                masked[str(key)] = mask_secrets(value)
        return masked
    if isinstance(mapping, list):
        return [mask_secrets(item) for item in mapping]
    return mapping


def clip_arguments(arguments: Any, max_bytes: int = _MAX_ARGUMENT_EVENT_BYTES) -> Any:
    """tool_call 事件最多 2KB，超出时降级为预览。"""

    if not isinstance(arguments, dict):
        return arguments
    if _size(arguments) <= max_bytes:
        return arguments
    preview = _cut_text(_dump(arguments), max(16, max_bytes // 2))
    return {"_truncated": True, "preview": preview}


def assert_safe_url(url: str, *, allow_loopback: bool = True) -> None:
    """校验 URL 协议与 IP 段；失败抛 40003。"""

    parsed = urlparse(url or "")
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise McpError(TOOL_URL_UNSAFE, "工具地址协议不合法")
    if parsed.scheme == "http" and not allow_loopback:
        raise McpError(TOOL_URL_UNSAFE, "工具地址必须使用 https")
    host = parsed.hostname
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        return
    if address.is_loopback and allow_loopback:
        return
    if address.is_private or address.is_loopback or address.is_link_local:
        raise McpError(TOOL_URL_UNSAFE, "工具地址指向内网")
    if address.is_reserved or address.is_multicast or address.is_unspecified:
        raise McpError(TOOL_URL_UNSAFE, "工具地址不合法")


def scan_url_arguments(arguments: Any, *, allow_loopback: bool = True) -> None:
    """扫描参数中的 URL，阻止内网地址被当作工具入参。"""

    if isinstance(arguments, dict):
        for value in arguments.values():
            scan_url_arguments(value, allow_loopback=allow_loopback)
        return
    if isinstance(arguments, list):
        for item in arguments:
            scan_url_arguments(item, allow_loopback=allow_loopback)
        return
    if isinstance(arguments, str) and arguments.lower().startswith(("http://", "https://")):
        assert_safe_url(arguments, allow_loopback=allow_loopback)
