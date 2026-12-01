package com.agenthub.chat.routing;

import com.agenthub.config.AppProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 模型路由：按任务复杂度在 economy / quality 两档之间选择，平衡成本与质量（docs/04 §3.10）。
 *
 * <p>决策放在 Java 控制面：路由结果、知识库与工具授权都已在此确定，且用量与成本按模型归集。</p>
 */
@Component
public class ModelRouter {

    private static final String ROUTE_DEEP = "deep";
    private static final String REASON_DEGRADED = "degraded";
    private static final String DEFAULT_MODEL = "deepseek-chat";
    private static final int DEFAULT_QUALITY_MIN_SCORE = 60;
    private static final int DEFAULT_LONG_CONTENT_CHARS = 200;

    private final AppProperties properties;

    public ModelRouter(AppProperties properties) {
        this.properties = properties;
    }

    /**
     * 依据路由与任务特征选择模型。
     *
     * @param route           路由结果 fast / deep
     * @param reason          路由依据，{@code degraded} 表示熔断降级
     * @param content         用户输入
     * @param kbIds           知识库范围
     * @param attachmentCount 临时附件数量
     * @param allowedTools    已授权工具逻辑名
     */
    public ModelDecision decide(String route,
                                String reason,
                                String content,
                                List<String> kbIds,
                                int attachmentCount,
                                List<String> allowedTools) {
        AppProperties.Agent agent = properties.agent();
        String fallback = StringUtils.hasText(agent.model()) ? agent.model() : DEFAULT_MODEL;
        AppProperties.Agent.ModelRouting cfg = agent.modelRouting();
        int complexity = complexity(route, content, kbIds, attachmentCount, allowedTools, cfg);
        if (cfg == null || !cfg.enabled()) {
            return new ModelDecision(fallback, "default", complexity, "routing_disabled");
        }

        boolean deep = ROUTE_DEEP.equals(route) && !REASON_DEGRADED.equals(reason);
        if (!deep) {
            return new ModelDecision(economyModel(cfg, fallback), "economy", complexity, "fast_route");
        }
        if (complexity < qualityMinScore(cfg)) {
            return new ModelDecision(economyModel(cfg, fallback), "economy", complexity, "below_threshold");
        }
        boolean hasTools = allowedTools != null && !allowedTools.isEmpty();
        if (hasTools && !cfg.qualitySupportsTools()) {
            // 工具能力优先：质量档不支持函数调用时不能承接含工具的请求
            return new ModelDecision(economyModel(cfg, fallback), "economy", complexity, "tool_capability");
        }
        return new ModelDecision(qualityModel(cfg, fallback), "quality", complexity, "high_complexity");
    }

    /**
     * 复杂度打分，0~100，规则保持可解释：路由主导，长文本、知识库、附件与工具逐步加分。
     */
    public int complexity(String route,
                          String content,
                          List<String> kbIds,
                          int attachmentCount,
                          List<String> allowedTools,
                          AppProperties.Agent.ModelRouting cfg) {
        int score = ROUTE_DEEP.equals(route) ? 40 : 10;
        int length = content == null ? 0 : content.length();
        int longChars = cfg == null || cfg.longContentChars() <= 0
                ? DEFAULT_LONG_CONTENT_CHARS : cfg.longContentChars();
        if (length >= longChars) {
            score += 20;
        } else if (length >= longChars / 2) {
            score += 10;
        }
        if (kbIds != null && !kbIds.isEmpty()) {
            score += 15;
        }
        if (attachmentCount > 0) {
            score += 10;
        }
        if (allowedTools != null && !allowedTools.isEmpty()) {
            score += 10;
        }
        return Math.min(100, score);
    }

    private static int qualityMinScore(AppProperties.Agent.ModelRouting cfg) {
        return cfg.qualityMinScore() > 0 ? cfg.qualityMinScore() : DEFAULT_QUALITY_MIN_SCORE;
    }

    private static String economyModel(AppProperties.Agent.ModelRouting cfg, String fallback) {
        return StringUtils.hasText(cfg.economyModel()) ? cfg.economyModel() : fallback;
    }

    private static String qualityModel(AppProperties.Agent.ModelRouting cfg, String fallback) {
        return StringUtils.hasText(cfg.qualityModel()) ? cfg.qualityModel() : fallback;
    }

    /**
     * @param model      本轮实际模型名
     * @param tier       default / economy / quality
     * @param complexity 复杂度分值 0~100
     * @param reason     决策依据
     */
    public record ModelDecision(String model, String tier, int complexity, String reason) {
    }
}
