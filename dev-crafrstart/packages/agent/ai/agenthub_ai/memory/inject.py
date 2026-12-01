"""记忆注入：把 Java 下发的记忆摘要拼成系统提示片段（docs/04 §8.5、docs/05 §11.9）。"""

from __future__ import annotations

from typing import Sequence

_HEADER = "以下为用户历史偏好，可能过时，仅作风格参考："


def build_memory_block(
    snippets: Sequence[str],
    *,
    token_budget: int,
    item_max_chars: int,
) -> tuple[str, list[str]]:
    """按条数与总预算裁剪；返回注入文本与真正生效的条目。"""

    lines: list[str] = []
    used = 0
    for raw in snippets:
        text = " ".join((raw or "").split())
        if not text:
            continue
        text = text[:item_max_chars]
        cost = len(text) + 2
        if lines and used + cost > token_budget:
            break
        lines.append(f"- {text}")
        used += cost
    if not lines:
        return "", []
    return f"{_HEADER}\n<memory>\n" + "\n".join(lines) + "\n</memory>", lines


def build_summary_block(summary: str | None) -> str:
    text = (summary or "").strip()
    if not text:
        return ""
    return f"<summary>\n{text}\n</summary>"


def build_system_prompt(
    system_prompt: str,
    *,
    memory_block: str = "",
    summary_block: str = "",
) -> str:
    """注入顺序：系统提示 → 记忆 → 摘要（docs/04 §8.5）。"""

    parts = [system_prompt.strip()]
    if memory_block:
        parts.append(memory_block)
    if summary_block:
        parts.append(summary_block)
    return "\n\n".join(part for part in parts if part)
