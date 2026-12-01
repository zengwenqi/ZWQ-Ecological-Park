package com.agenthub.eval.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.eval.dto.EvalRunConfig;
import com.agenthub.eval.dto.RetrievalConfig;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 评测配置校验与缺省值归一，契约见 05 §12.6 与 §14.7 的 60007。
 *
 * <p>纯静态逻辑，便于单元测试；校验失败的提示统一为中文，直接展示给前端。</p>
 */
public final class EvalConfigValidator {

    public static final String DEFAULT_MODEL = "deepseek-chat";
    public static final int DEFAULT_CONCURRENCY = 5;
    public static final int DEFAULT_SEED = 42;
    public static final int DEFAULT_DENSE_TOP_K = 20;
    public static final int DEFAULT_SPARSE_TOP_K = 20;
    public static final int DEFAULT_RERANK_TOP_K = 5;
    public static final int DEFAULT_RRF_K = 60;
    public static final double DEFAULT_RERANK_MIN_SCORE = 0.2D;
    public static final boolean DEFAULT_RERANK_ENABLED = true;
    public static final int DEFAULT_MAX_TOKENS = 1024;

    private static final int TOP_K_MIN = 1;
    private static final int TOP_K_MAX = 100;
    private static final int RRF_K_MIN = 1;
    private static final int RRF_K_MAX = 1000;
    private static final int CONCURRENCY_MIN = 1;
    private static final int CONCURRENCY_MAX = 10;
    private static final int MAX_TOKENS_MIN = 64;
    private static final int MAX_TOKENS_MAX = 8192;

    private EvalConfigValidator() {
    }

    /**
     * 校验并补齐缺省值；配置非法时抛出 60007。
     */
    public static EvalRunConfig normalize(EvalRunConfig config) {
        if (config == null) {
            throw invalid("评测配置不能为空");
        }
        String model;
        if (config.model() == null) {
            model = DEFAULT_MODEL;
        } else if (!StringUtils.hasText(config.model())) {
            throw invalid("model 不能为空白");
        } else {
            model = config.model().trim();
        }
        String judgeModel = StringUtils.hasText(config.judgeModel())
                ? config.judgeModel().trim()
                : model;

        RetrievalConfig retrieval = config.retrieval();
        int denseTopK = topK("denseTopK",
                retrieval == null ? null : retrieval.denseTopK(), DEFAULT_DENSE_TOP_K);
        int sparseTopK = topK("sparseTopK",
                retrieval == null ? null : retrieval.sparseTopK(), DEFAULT_SPARSE_TOP_K);
        int rerankTopK = topK("rerankTopK",
                retrieval == null ? null : retrieval.rerankTopK(), DEFAULT_RERANK_TOP_K);
        int rrfK = rrfK(retrieval == null ? null : retrieval.rrfK());
        double rerankMinScore = rerankMinScore(retrieval == null ? null : retrieval.rerankMinScore());

        int concurrency = config.concurrency() == null ? DEFAULT_CONCURRENCY : config.concurrency();
        if (concurrency < CONCURRENCY_MIN || concurrency > CONCURRENCY_MAX) {
            throw invalid("concurrency 需在 " + CONCURRENCY_MIN + "-" + CONCURRENCY_MAX + " 之间");
        }
        int seed = config.seed() == null ? DEFAULT_SEED : config.seed();
        int maxTokens = maxTokens(config.maxTokens());
        boolean rerankEnabled = retrieval == null || retrieval.rerankEnabled() == null
                ? DEFAULT_RERANK_ENABLED
                : retrieval.rerankEnabled();

        List<String> kbIds = config.kbIds() == null ? List.of() : List.copyOf(config.kbIds());
        Map<String, Integer> promptVersions = config.promptVersions() == null
                ? Map.of()
                : Map.copyOf(config.promptVersions());
        return new EvalRunConfig(kbIds,
                new RetrievalConfig(denseTopK, sparseTopK, rerankTopK, rrfK, rerankMinScore, rerankEnabled),
                promptVersions, model, judgeModel, concurrency, seed, maxTokens);
    }

    private static int maxTokens(Integer value) {
        int resolved = value == null ? DEFAULT_MAX_TOKENS : value;
        if (resolved < MAX_TOKENS_MIN || resolved > MAX_TOKENS_MAX) {
            throw invalid("maxTokens 需在 " + MAX_TOKENS_MIN + "-" + MAX_TOKENS_MAX + " 之间");
        }
        return resolved;
    }

    private static int topK(String name, Integer value, int defaultValue) {
        int resolved = value == null ? defaultValue : value;
        if (resolved < TOP_K_MIN || resolved > TOP_K_MAX) {
            throw invalid(name + " 需在 " + TOP_K_MIN + "-" + TOP_K_MAX + " 之间");
        }
        return resolved;
    }

    private static int rrfK(Integer value) {
        int resolved = value == null ? DEFAULT_RRF_K : value;
        if (resolved < RRF_K_MIN || resolved > RRF_K_MAX) {
            throw invalid("rrfK 需在 " + RRF_K_MIN + "-" + RRF_K_MAX + " 之间");
        }
        return resolved;
    }

    private static double rerankMinScore(Double value) {
        double resolved = value == null ? DEFAULT_RERANK_MIN_SCORE : value;
        if (resolved < 0D || resolved > 1D) {
            throw invalid("rerankMinScore 需在 0-1 之间");
        }
        return resolved;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.EVAL_CONFIG_INVALID, message);
    }
}
