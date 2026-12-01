"""表格理解：Markdown 表格结构化，用于索引增强与上下文表格视图（docs/04 §7.20）。

Java 侧文档解析会把表格转成 Markdown（docs/04 §6.3），但入库切片仍是原始
管道符文本，BM25 对「列名 + 单元格」的匹配较弱，生成侧也难以直接读取表格。
本模块只做纯文本解析，不依赖外部服务：

- `extract_tables()`：识别 GFM 表格（表头 + 分隔行 + 数据行）。
- `index_text()`：把表格行规范化为「列名=值」文本，追加到 BM25 索引文本；
  Qdrant 向量与落库内容均不变。
- `table_view()`：检索装箱时把命中切片中的表格渲染成结构化视图，附在上下文后。
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field

_SEPARATOR_RE = re.compile(r"^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$")
_ESCAPED_PIPE = "\u0000"


@dataclass(slots=True)
class TableBlock:
    """单个 Markdown 表格。"""

    headers: list[str] = field(default_factory=list)
    rows: list[list[str]] = field(default_factory=list)

    @property
    def row_count(self) -> int:
        return len(self.rows)


def _split_row(line: str) -> list[str]:
    raw = line.strip()
    if raw.startswith("|"):
        raw = raw[1:]
    if raw.endswith("|") and not raw.endswith("\\|"):
        raw = raw[:-1]
    cells = raw.replace("\\|", _ESCAPED_PIPE).split("|")
    return [cell.replace(_ESCAPED_PIPE, "|").strip() for cell in cells]


def _clean_cell(value: str, max_chars: int) -> str:
    text = re.sub(r"\s+", " ", value or "").strip()
    return text[:max_chars] + "…" if len(text) > max_chars else text


def extract_tables(text: str, *, min_rows: int = 1) -> list[TableBlock]:
    """识别文本中的 GFM 表格；数据行少于 `min_rows` 的表格忽略。"""

    if not text or "|" not in text:
        return []
    lines = text.splitlines()
    tables: list[TableBlock] = []
    index = 0
    while index + 1 < len(lines):
        header = lines[index]
        separator = lines[index + 1]
        if "|" not in header or not _SEPARATOR_RE.match(separator):
            index += 1
            continue
        headers = _split_row(header)
        rows: list[list[str]] = []
        cursor = index + 2
        while cursor < len(lines) and "|" in lines[cursor] and lines[cursor].strip():
            rows.append(_split_row(lines[cursor]))
            cursor += 1
        if headers and len(rows) >= min_rows:
            tables.append(TableBlock(headers=headers, rows=rows))
        index = max(cursor, index + 2)
    return tables


def _row_text(headers: list[str], row: list[str], *, cell_max_chars: int) -> str:
    pairs: list[str] = []
    for position, value in enumerate(row):
        cleaned = _clean_cell(value, cell_max_chars)
        if not cleaned:
            continue
        name = headers[position] if position < len(headers) else f"列{position + 1}"
        name = _clean_cell(name, cell_max_chars) or f"列{position + 1}"
        pairs.append(f"{name}={cleaned}")
    return "；".join(pairs)


def _render(block: TableBlock, *, max_rows: int, cell_max_chars: int) -> list[str]:
    lines: list[str] = []
    for offset, row in enumerate(block.rows[:max_rows]):
        body = _row_text(block.headers, row, cell_max_chars=cell_max_chars)
        if body:
            lines.append(f"第{offset + 1}行：{body}")
    return lines


def index_text(
    text: str,
    *,
    min_rows: int = 1,
    max_rows: int = 20,
    cell_max_chars: int = 60,
    max_chars: int = 1200,
) -> str:
    """返回用于 BM25 的索引文本；无表格时原样返回。"""

    tables = extract_tables(text, min_rows=min_rows)
    if not tables:
        return text
    lines: list[str] = []
    for position, table in enumerate(tables):
        rendered = _render(table, max_rows=max_rows, cell_max_chars=cell_max_chars)
        if rendered:
            lines.append(f"表格{position + 1}")
            lines.extend(rendered)
    if not lines:
        return text
    extra = "\n".join(lines)
    if len(extra) > max_chars:
        extra = extra[:max_chars] + "…"
    return f"{text}\n\n[表格结构化]\n{extra}"


def table_view(
    text: str,
    *,
    min_rows: int = 1,
    max_rows: int = 20,
    cell_max_chars: int = 60,
    max_chars: int = 1200,
) -> str:
    """返回上下文表格视图；无表格时返回空串。"""

    tables = extract_tables(text, min_rows=min_rows)
    if not tables:
        return ""
    lines: list[str] = []
    for position, table in enumerate(tables):
        rendered = _render(table, max_rows=max_rows, cell_max_chars=cell_max_chars)
        if rendered:
            lines.append(f"表格{position + 1}")
            lines.extend(rendered)
    if not lines:
        return ""
    body = "\n".join(lines)
    if len(body) > max_chars:
        body = body[:max_chars] + "…"
    return f"[表格视图]\n{body}"
