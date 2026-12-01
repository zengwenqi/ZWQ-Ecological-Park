package com.agenthub.export;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CSV 转义规则用例：逗号、引号、换行必须按 RFC 4180 包裹并转义。
 */
class ExportServiceTest {

    @Test
    void plainValueShouldStayUnchanged() {
        assertEquals("abc", ExportService.csv("abc"));
        assertEquals("", ExportService.csv(null));
    }

    @Test
    void valueWithSeparatorsShouldBeQuoted() {
        assertEquals("\"a,b\"", ExportService.csv("a,b"));
        assertEquals("\"line1\nline2\"", ExportService.csv("line1\nline2"));
        assertEquals("\"say \"\"hi\"\"\"", ExportService.csv("say \"hi\""));
    }
}
