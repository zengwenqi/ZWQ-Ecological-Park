package com.agenthub.eval.service;

import com.agenthub.eval.entity.EvalResult;
import com.agenthub.eval.vo.ChangedCaseVO;
import com.agenthub.eval.vo.EvalCompareVO;
import com.agenthub.eval.vo.MetricCompareVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 指标聚合与运行对比，覆盖均值、成本、delta 与显著性判定。
 */
class EvalMetricsCalculatorTest {

    @Test
    void aggregatesOnlySuccessfulResults() {
        EvalResult first = result("case_1", EvalResult.STATUS_SUCCESS, 0.5D, 0.4D, 0.8D, 100, 1000, 500);
        first.setAnswer("答案");
        first.setCitationsJson(List.of("chunk_1"));

        EvalResult second = result("case_2", EvalResult.STATUS_SUCCESS, 1.0D, 0.6D, 1.0D, 300, 2000, 1000);
        second.setAnswer("答案");
        second.setCitationsJson(List.of());

        EvalResult failed = result("case_3", EvalResult.STATUS_FAILED, 0.0D, 0.0D, 0.0D, 0, 0, 0);

        Map<String, Object> metrics = EvalMetricsCalculator.aggregate(List.of(first, second, failed));

        assertThat(number(metrics, "recall")).isEqualTo(0.75D);
        assertThat(number(metrics, "mrr")).isEqualTo(0.5D);
        assertThat(number(metrics, "faithfulness")).isEqualTo(0.9D);
        assertThat(number(metrics, "emptyRate")).isEqualTo(0.0D);
        assertThat(number(metrics, "citationCoverage")).isEqualTo(0.5D);
        assertThat(number(metrics, "avgFirstTokenMs")).isEqualTo(200.0D);
        assertThat(number(metrics, "totalCost")).isCloseTo(0.018D, within(0.000001D));
    }

    @Test
    void aggregateOfEmptyResultsIsZero() {
        Map<String, Object> metrics = EvalMetricsCalculator.aggregate(List.of());

        for (String name : EvalMetricsCalculator.COMPARE_METRICS) {
            assertThat(number(metrics, name)).isEqualTo(0.0D);
        }
        assertThat(number(metrics, "emptyRate")).isEqualTo(0.0D);
        assertThat(number(metrics, "totalCost")).isEqualTo(0.0D);
    }

    @Test
    void compareReportsPositiveDeltaAsSignificant() {
        List<EvalResult> base = List.of(
                result("case_1", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.5D, 100, 100, 100),
                result("case_2", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.5D, 100, 100, 100));
        List<EvalResult> target = List.of(
                result("case_1", EvalResult.STATUS_SUCCESS, 0.9D, 0.9D, 0.9D, 100, 100, 100),
                result("case_2", EvalResult.STATUS_SUCCESS, 0.9D, 0.9D, 0.9D, 100, 100, 100));

        EvalCompareVO compare = EvalMetricsCalculator.compare(base, target, Map.of());

        MetricCompareVO recall = metric(compare, "recall");
        assertThat(recall.base()).isEqualTo(0.5D);
        assertThat(recall.target()).isEqualTo(0.9D);
        assertThat(recall.delta()).isEqualTo(0.4D);
        assertThat(recall.ciLow()).isEqualTo(0.4D);
        assertThat(recall.ciHigh()).isEqualTo(0.4D);
        assertThat(recall.significant()).isTrue();
    }

    @Test
    void compareTreatsWideSpreadAsNotSignificant() {
        List<EvalResult> base = List.of(
                result("case_1", EvalResult.STATUS_SUCCESS, 0.1D, 0.5D, 0.5D, 100, 100, 100),
                result("case_2", EvalResult.STATUS_SUCCESS, 0.9D, 0.5D, 0.5D, 100, 100, 100));
        List<EvalResult> target = List.of(
                result("case_1", EvalResult.STATUS_SUCCESS, 0.2D, 0.5D, 0.5D, 100, 100, 100),
                result("case_2", EvalResult.STATUS_SUCCESS, 0.9D, 0.5D, 0.5D, 100, 100, 100));

        EvalCompareVO compare = EvalMetricsCalculator.compare(base, target, Map.of());

        MetricCompareVO recall = metric(compare, "recall");
        assertThat(recall.delta()).isEqualTo(0.05D);
        assertThat(recall.ciLow()).isLessThan(0.0D);
        assertThat(recall.ciHigh()).isGreaterThan(0.0D);
        assertThat(recall.significant()).isFalse();
    }

    @Test
    void compareClassifiesChangedCasesByFaithfulness() {
        Map<String, String> caseKeys = new LinkedHashMap<>();
        caseKeys.put("r1", "case_a");
        caseKeys.put("r2", "case_b");
        caseKeys.put("r3", "case_c");

        List<EvalResult> base = List.of(
                result("r1", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.5D, 100, 100, 100),
                result("r2", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.9D, 100, 100, 100),
                result("r3", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.5D, 100, 100, 100));
        List<EvalResult> target = List.of(
                result("r1", EvalResult.STATUS_SUCCESS, 0.6D, 0.5D, 0.8D, 100, 100, 100),
                result("r2", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.6D, 100, 100, 100),
                result("r3", EvalResult.STATUS_SUCCESS, 0.5D, 0.5D, 0.52D, 100, 100, 100));

        EvalCompareVO compare = EvalMetricsCalculator.compare(base, target, caseKeys);

        assertThat(compare.changedCases()).hasSize(3);
        ChangedCaseVO improved = compare.changedCases().get(0);
        assertThat(improved.caseKey()).isEqualTo("case_a");
        assertThat(improved.recallDelta()).isEqualTo(0.1D);
        assertThat(improved.faithfulnessDelta()).isEqualTo(0.3D);
        assertThat(improved.change()).isEqualTo("improved");
        assertThat(compare.changedCases().get(1).change()).isEqualTo("regressed");
        assertThat(compare.changedCases().get(2).change()).isEqualTo("unchanged");
    }

    @Test
    void mockMetricIsDeterministicAndWithinRange() {
        double first = EvalMetricsCalculator.mockMetric("case_a", 42, "recall", 0.6D, 1.0D);
        double second = EvalMetricsCalculator.mockMetric("case_a", 42, "recall", 0.6D, 1.0D);
        double other = EvalMetricsCalculator.mockMetric("case_b", 42, "recall", 0.6D, 1.0D);

        assertThat(first).isEqualTo(second);
        assertThat(first).isBetween(0.6D, 1.0D);
        assertThat(other).isNotEqualTo(first);

        int latency = EvalMetricsCalculator.mockInt("case_a", 42, "latency", 600, 3000);
        assertThat(latency).isBetween(600, 3000);
        assertThat(EvalMetricsCalculator.mockInt("case_a", 42, "latency", 600, 3000)).isEqualTo(latency);
    }

    private static EvalResult result(String caseId,
                                     String status,
                                     double recall,
                                     double mrr,
                                     double faithfulness,
                                     int firstTokenMs,
                                     int tokensIn,
                                     int tokensOut) {
        EvalResult result = new EvalResult();
        result.setCaseId(caseId);
        result.setStatus(status);
        result.setRecall(BigDecimal.valueOf(recall));
        result.setMrr(BigDecimal.valueOf(mrr));
        result.setFaithfulness(BigDecimal.valueOf(faithfulness));
        result.setRelevancy(BigDecimal.valueOf(recall));
        result.setContextPrecision(BigDecimal.valueOf(mrr));
        result.setFirstTokenMs(firstTokenMs);
        result.setTokensIn(tokensIn);
        result.setTokensOut(tokensOut);
        return result;
    }

    private static double number(Map<String, Object> metrics, String name) {
        return ((Number) metrics.get(name)).doubleValue();
    }

    private static MetricCompareVO metric(EvalCompareVO compare, String name) {
        return compare.metrics().stream()
                .filter(item -> name.equals(item.name()))
                .findFirst()
                .orElseThrow();
    }
}
