package com.agenthub.tool.service;

import com.agenthub.tool.vo.ToolCallLogVO;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-08：调用日志 CSV 导出格式与转义。
 */
class ToolCallLogCsvTest {

    @Test
    void rendersHeaderAndEscapesQuotesAndNewlines() {
        ToolCallLogVO row = new ToolCallLogVO("id1", "trace1", "u1", "张三",
                "weather.get_weather", "success", 12,
                "{\"city\":\"北京\"}\n第二行", "{}", 1793583000000L);

        String text = new String(ToolCatalogService.renderCsv(List.of(row)), StandardCharsets.UTF_8);

        assertThat(text).startsWith("\uFEFF时间,工具,调用人,状态,耗时(ms),入参摘要,链路");
        assertThat(text).contains(",\"weather.get_weather\",\"张三\",\"success\",12,");
        assertThat(text).contains("{\"\"city\"\":\"\"北京\"\"} 第二行");
        assertThat(text).endsWith("\"trace1\"\n");
    }

    @Test
    void rendersOnlyHeaderWhenNoRows() {
        String text = new String(ToolCatalogService.renderCsv(List.of()), StandardCharsets.UTF_8);

        assertThat(text).isEqualTo("\uFEFF时间,工具,调用人,状态,耗时(ms),入参摘要,链路\n");
    }

    @Test
    void fallsBackToUserIdWhenNicknameMissing() {
        ToolCallLogVO row = new ToolCallLogVO("id2", "trace2", "u2", "",
                "weather.get_forecast", "timeout", 10000, null, null, 1793583000000L);

        String text = new String(ToolCatalogService.renderCsv(List.of(row)), StandardCharsets.UTF_8);

        assertThat(text).contains(",\"weather.get_forecast\",\"u2\",\"timeout\",10000,\"\",\"trace2\"");
    }
}
