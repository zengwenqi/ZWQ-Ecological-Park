package com.agenthub.tool.service;

import com.agenthub.tool.entity.ToolDefinition;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 工具目录的本地模拟实现。
 *
 * <p>真实同步由 Java 调用 MCP 服务的 {@code tools/list} 完成；未接入前按 slug 返回
 * 预置目录，保证注册、同步、市场、试用四条链路可端到端验证。</p>
 */
public final class MockToolCatalog {

    private MockToolCatalog() {
    }

    public static List<ToolDefinition> presets(String slug) {
        String key = slug == null ? "" : slug.toLowerCase(Locale.ROOT);
        if (key.contains("weather")) {
            return List.of(new ToolDefinition("get_weather", "查询指定城市当天的天气",
                            schema(Map.of(
                                    "city", Map.of("type", "string", "description", "城市名称"),
                                    "date", Map.of("type", "string", "description", "日期，YYYY-MM-DD")),
                                    List.of("city"))),
                    new ToolDefinition("get_forecast", "查询未来三天的天气预报",
                            schema(Map.of(
                                    "city", Map.of("type", "string", "description", "城市名称"),
                                    "days", Map.of("type", "integer", "description", "预报天数，1-7")),
                                    List.of("city"))));
        }
        if (key.contains("search") || key.contains("web")) {
            return List.of(new ToolDefinition("search", "联网检索并返回摘要",
                    schema(Map.of(
                            "query", Map.of("type", "string", "description", "检索词"),
                            "topK", Map.of("type", "integer", "description", "返回条数，默认 3")),
                            List.of("query"))));
        }
        return List.of(new ToolDefinition("echo", "回显入参，用于连通性自检",
                        schema(Map.of("text", Map.of("type", "string", "description", "任意文本")),
                                List.of("text"))),
                new ToolDefinition("ping", "探测服务存活",
                        schema(Map.of(), List.of())));
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "properties", properties, "required", required);
    }
}
