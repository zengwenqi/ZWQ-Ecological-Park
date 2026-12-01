package com.agenthub.eval.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.eval.dto.EvalRunConfig;
import com.agenthub.eval.dto.RetrievalConfig;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 评测配置校验与缺省值归一，覆盖合法与非法两类输入。
 */
class EvalConfigValidatorTest {

    @Test
    void fillsDefaultsWhenOptionalFieldsMissing() {
        EvalRunConfig normalized = EvalConfigValidator.normalize(
                new EvalRunConfig(null, null, null, null, null, null, null, null));

        assertThat(normalized.model()).isEqualTo(EvalConfigValidator.DEFAULT_MODEL);
        assertThat(normalized.judgeModel()).isEqualTo(EvalConfigValidator.DEFAULT_MODEL);
        assertThat(normalized.concurrency()).isEqualTo(EvalConfigValidator.DEFAULT_CONCURRENCY);
        assertThat(normalized.seed()).isEqualTo(EvalConfigValidator.DEFAULT_SEED);
        assertThat(normalized.kbIds()).isEmpty();
        assertThat(normalized.promptVersions()).isEmpty();
        assertThat(normalized.retrieval().denseTopK()).isEqualTo(EvalConfigValidator.DEFAULT_DENSE_TOP_K);
        assertThat(normalized.retrieval().sparseTopK()).isEqualTo(EvalConfigValidator.DEFAULT_SPARSE_TOP_K);
        assertThat(normalized.retrieval().rerankTopK()).isEqualTo(EvalConfigValidator.DEFAULT_RERANK_TOP_K);
        assertThat(normalized.retrieval().rrfK()).isEqualTo(EvalConfigValidator.DEFAULT_RRF_K);
        assertThat(normalized.retrieval().rerankMinScore())
                .isEqualTo(EvalConfigValidator.DEFAULT_RERANK_MIN_SCORE);
        assertThat(normalized.retrieval().rerankEnabled()).isTrue();
        assertThat(normalized.maxTokens()).isEqualTo(EvalConfigValidator.DEFAULT_MAX_TOKENS);
    }

    @Test
    void keepsExplicitValues() {
        EvalRunConfig normalized = EvalConfigValidator.normalize(new EvalRunConfig(
                List.of("kb_1"),
                new RetrievalConfig(10, 10, 3, 30, 0.35D, false),
                Map.of("rag.answer", 5),
                " deepseek-reasoner ",
                null,
                3,
                7,
                2048));

        assertThat(normalized.model()).isEqualTo("deepseek-reasoner");
        assertThat(normalized.judgeModel()).isEqualTo("deepseek-reasoner");
        assertThat(normalized.concurrency()).isEqualTo(3);
        assertThat(normalized.seed()).isEqualTo(7);
        assertThat(normalized.kbIds()).containsExactly("kb_1");
        assertThat(normalized.promptVersions()).containsEntry("rag.answer", 5);
        assertThat(normalized.retrieval().rerankMinScore()).isEqualTo(0.35D);
        assertThat(normalized.retrieval().rerankEnabled()).isFalse();
        assertThat(normalized.maxTokens()).isEqualTo(2048);
    }

    @Test
    void rejectsNullConfig() {
        assertThatThrownBy(() -> EvalConfigValidator.normalize(null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.EVAL_CONFIG_INVALID));
    }

    @Test
    void rejectsOutOfRangeTopK() {
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), new RetrievalConfig(0, 20, 5, 60, 0.2D, true), Map.of(), "m", null, 5, 42, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), new RetrievalConfig(20, 101, 5, 60, 0.2D, true), Map.of(), "m", null, 5, 42, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), new RetrievalConfig(20, 20, 5, 1001, 0.2D, true), Map.of(), "m", null, 5, 42, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), new RetrievalConfig(20, 20, 5, 60, 1.5D, true), Map.of(), "m", null, 5, 42, null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsInvalidConcurrencyAndBlankModel() {
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), null, Map.of(), "m", null, 11, 42, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), null, Map.of(), "m", null, 0, 42, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), null, Map.of(), "  ", null, 5, 42, null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsOutOfRangeMaxTokens() {
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), null, Map.of(), "m", null, 5, 42, 63)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> EvalConfigValidator.normalize(new EvalRunConfig(
                List.of(), null, Map.of(), "m", null, 5, 42, 8193)))
                .isInstanceOf(BusinessException.class);
    }
}
