"""表格理解：Markdown 表格解析、索引增强与上下文表格视图（docs/04 §7.20）。"""

from __future__ import annotations

from agenthub_ai.rag.pack import pack_context
from agenthub_ai.rag.retrieve.service import Hit
from agenthub_ai.rag.tables import extract_tables, index_text, table_view

TABLE_TEXT = """住宿标准如下：

| 城市 | 标准（元/晚） | 备注 |
| --- | --- | --- |
| 北京 | 600 | 含早餐 |
| 上海 | 550 | - |

以上为标准。"""


def test_extract_tables_parses_header_and_rows():
    tables = extract_tables(TABLE_TEXT)

    assert len(tables) == 1
    assert tables[0].headers == ["城市", "标准（元/晚）", "备注"]
    assert tables[0].row_count == 2
    assert tables[0].rows[0] == ["北京", "600", "含早餐"]


def test_extract_tables_honors_min_rows():
    assert extract_tables(TABLE_TEXT, min_rows=3) == []


def test_extract_tables_keeps_escaped_pipe():
    text = "| 名称 | 说明 |\n| --- | --- |\n| A | 甲\\|乙 |"

    tables = extract_tables(text)

    assert tables[0].rows[0] == ["A", "甲|乙"]


def test_index_text_returns_original_without_table():
    text = "普通段落，没有表格。"

    assert index_text(text) == text


def test_index_text_appends_structured_rows():
    augmented = index_text(TABLE_TEXT)

    assert augmented.startswith(TABLE_TEXT)
    assert "[表格结构化]" in augmented
    assert "表格1" in augmented
    assert "第1行：城市=北京；标准（元/晚）=600；备注=含早餐" in augmented
    # 空单元格不参与拼接
    assert "第2行：城市=上海；标准（元/晚）=550" in augmented


def test_index_text_truncates_cell_and_caps_rows():
    long_cell = "长" * 20
    text = f"| 列 | 值 |\n| --- | --- |\n| a | {long_cell} |\n| b | 2 |\n| c | 3 |"

    augmented = index_text(text, max_rows=2, cell_max_chars=8)

    assert "长" * 8 + "…" in augmented
    assert "第3行" not in augmented


def test_table_view_returns_empty_without_table():
    assert table_view("没有表格的内容") == ""


def test_table_view_prefixes_section():
    view = table_view(TABLE_TEXT)

    assert view.startswith("[表格视图]")
    assert "城市=北京" in view


def _hit() -> Hit:
    return Hit(
        chunk_id="c1",
        doc_id="d1",
        score=0.9,
        snippet="住宿标准",
        title="差旅制度",
        parent_id="p1",
        context=TABLE_TEXT,
    )


def test_pack_context_appends_table_view_when_enabled():
    packed = pack_context([_hit()], table_enabled=True)

    assert "[表格视图]" in packed.block
    assert "城市=北京" in packed.block


def test_pack_context_unchanged_when_disabled():
    packed = pack_context([_hit()])

    assert "[表格视图]" not in packed.block
    assert "[表格结构化]" not in packed.block
