package com.agenthub.eval.service;

import com.agenthub.eval.entity.EvalResult;
import com.agenthub.eval.vo.ChangedCaseVO;
import com.agenthub.eval.vo.EvalCompareVO;
import com.agenthub.eval.vo.MetricCompareVO;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 评测指标聚合与运行对比，契约见 05 §12.6。
 *
 * <p>Mock 执行器用字符串哈希生成确定性指标，避免依赖 Python 侧 judge；
 * 对比的 95% 置信区间采用两运行逐用例指标标准误的近似值（±1.96·SE），
 * 足以判断改动是否带来稳定的方向性提升。</p>
 */
public final class EvalMetricsCalculator {

    /** 对比展示的指标顺序，与契约一致 */
    public static final List<String> COMPARE_METRICS =
            List.of("recall", "mrr", "faithfulness", "relevancy", "contextPrecision");

    public static final double COST_PER_INPUT_TOKEN = 0.000002D;
    public static final double COST_PER_OUTPUT_TOKEN = 0.000008D;

    /** 变化判定阈值：忠实度差值绝对值达到该值视为有变化 */
    private static final double CHANGE_THRESHOLD = 0.1D;
    private static final double Z_95 = 1.96D;

    private EvalMetricsCalculator() {
    }

    /**
     * 汇总成功用例的均值指标，空结果返回全 0 结构，保证前端字段稳定。
     */
    public static Map<String, Object> aggregate(List<EvalResult> results) {
        List<EvalResult> success = results == null ? List.of() : results.stream()
                .filter(result -> EvalResult.STATUS_SUCCESS.equals(result.getStatus()))
                .toList();
        Map<String, Object> metrics = new LinkedHashMap<>();
        for (String name : COMPARE_METRICS) {
            metrics.put(name, round4(mean(success, result -> metricValue(result, name))));
        }
        long emptyAnswers = success.stream()
                .filter(result -> result.getAnswer() == null || result.getAnswer().isBlank())
                .count();
        long cited = success.stream()
                .filter(result -> result.getCitationsJson() != null && !result.getCitationsJson().isEmpty())
                .count();
        double emptyRate = success.isEmpty() ? 0D : (double) emptyAnswers / success.size();
        double citationCoverage = success.isEmpty() ? 0D : (double) cited / success.size();
        double avgFirstToken = mean(success, result -> value(result.getFirstTokenMs()));
        double totalCost = success.stream()
                .mapToDouble(result -> value(result.getTokensIn()) * COST_PER_INPUT_TOKEN
                        + value(result.getTokensOut()) * COST_PER_OUTPUT_TOKEN)
                .sum();
        metrics.put("emptyRate", round4(emptyRate));
        metrics.put("citationCoverage", round4(citationCoverage));
        metrics.put("avgFirstTokenMs", round4(avgFirstToken));
        metrics.put("totalCost", round6(totalCost));
        return metrics;
    }

    /**
     * 对比两个运行的指标与逐用例变化，任一运行缺少用例时只比较交集。
     *
     * @param caseKeys 用例标识到业务键的映射，用于按 caseKey 对齐
     */
    public static EvalCompareVO compare(List<EvalResult> baseResults,
                                        List<EvalResult> targetResults,
                                        Map<String, String> caseKeys) {
        List<EvalResult> base = baseResults == null ? List.of() : baseResults;
        List<EvalResult> target = targetResults == null ? List.of() : targetResults;
        Map<String, String> keys = caseKeys == null ? Map.of() : caseKeys;

        Map<String, Object> baseMetrics = aggregate(base);
        Map<String, Object> targetMetrics = aggregate(target);
        List<MetricCompareVO> metrics = new ArrayList<>();
        for (String name : COMPARE_METRICS) {
            double baseMean = toDouble(baseMetrics.get(name));
            double targetMean = toDouble(targetMetrics.get(name));
            double delta = targetMean - baseMean;
            double standardError = Math.sqrt(varianceOverN(base, name) + varianceOverN(target, name));
            double margin = Z_95 * standardError;
            double ciLow = round4(delta - margin);
            double ciHigh = round4(delta + margin);
            metrics.add(new MetricCompareVO(name, round4(baseMean), round4(targetMean), round4(delta),
                    ciLow, ciHigh, ciLow > 0D || ciHigh < 0D));
        }
        return new EvalCompareVO(metrics, changedCases(base, target, keys));
    }

    private static List<ChangedCaseVO> changedCases(List<EvalResult> base,
                                                    List<EvalResult> target,
                                                    Map<String, String> caseKeys) {
        Map<String, EvalResult> baseByKey = byCaseKey(base, caseKeys);
        Map<String, EvalResult> targetByKey = byCaseKey(target, caseKeys);
        Set<String> keys = new TreeMap<>(baseByKey).keySet();
        Set<String> ordered = new LinkedHashSet<>(keys);
        ordered.retainAll(targetByKey.keySet());

        List<ChangedCaseVO> changed = new ArrayList<>();
        for (String key : ordered) {
            EvalResult baseResult = baseByKey.get(key);
            EvalResult targetResult = targetByKey.get(key);
            double recallDelta = round4(value(targetResult.getRecall()) - value(baseResult.getRecall()));
            double faithfulnessDelta = round4(value(targetResult.getFaithfulness())
                    - value(baseResult.getFaithfulness()));
            String change;
            if (Math.abs(faithfulnessDelta) >= CHANGE_THRESHOLD) {
                change = faithfulnessDelta > 0D ? "improved" : "regressed";
            } else {
                change = "unchanged";
            }
            changed.add(new ChangedCaseVO(baseResult.getCaseId(), key, recallDelta,
                    faithfulnessDelta, change));
        }
        return changed;
    }

    private static Map<String, EvalResult> byCaseKey(List<EvalResult> results, Map<String, String> caseKeys) {
        Map<String, EvalResult> indexed = new LinkedHashMap<>();
        for (EvalResult result : results) {
            String key = caseKeys.getOrDefault(result.getCaseId(), result.getCaseId());
            indexed.putIfAbsent(key, result);
        }
        return indexed;
    }

    private static double varianceOverN(List<EvalResult> results, String metric) {
        List<Double> values = results.stream()
                .map(result -> metricValue(result, metric))
                .filter(value -> value != null)
                .toList();
        if (values.size() < 2) {
            return 0D;
        }
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0D);
        double sum = values.stream().mapToDouble(value -> (value - mean) * (value - mean)).sum();
        return sum / (values.size() - 1) / values.size();
    }

    private static double mean(List<EvalResult> results, Function<EvalResult, Double> extractor) {
        return results.stream()
                .map(extractor)
                .filter(value -> value != null)
                .mapToDouble(Double::doubleValue)
                .average()
                .orElse(0D);
    }

    /**
     * 逐用例生成 0.60~1.00 的确定性指标：同一 caseKey + seed 每次运行结果一致。
     */
    public static double mockMetric(String caseKey, int seed, String dimension, double min, double max) {
        double ratio = unitInterval(hash(caseKey, seed, dimension));
        return round4(min + (max - min) * ratio);
    }

    /**
     * 逐用例生成区间内的确定性整数指标。
     */
    public static int mockInt(String caseKey, int seed, String dimension, int min, int max) {
        double ratio = unitInterval(hash(caseKey, seed, dimension));
        return min + (int) Math.floor((max - min + 1) * ratio);
    }

    private static long hash(String caseKey, int seed, String dimension) {
        long hash = 1125899906842597L;
        String material = (caseKey == null ? "" : caseKey) + "|" + seed + "|" + dimension;
        for (int i = 0; i < material.length(); i++) {
            hash = 31 * hash + material.charAt(i);
        }
        // splitmix64 混淆，避免相邻字符串产生相近的取值
        long mixed = hash + 0x9E3779B97F4A7C15L;
        mixed = (mixed ^ (mixed >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        return mixed ^ (mixed >>> 31);
    }

    private static double unitInterval(long hash) {
        return (hash >>> 11) * 0x1.0p-53;
    }

    private static Double metricValue(EvalResult result, String name) {
        BigDecimal value = switch (name) {
            case "recall" -> result.getRecall();
            case "mrr" -> result.getMrr();
            case "faithfulness" -> result.getFaithfulness();
            case "relevancy" -> result.getRelevancy();
            case "contextPrecision" -> result.getContextPrecision();
            default -> null;
        };
        return value == null ? null : value.doubleValue();
    }

    private static double value(Integer number) {
        return number == null ? 0D : number.doubleValue();
    }

    private static double value(BigDecimal number) {
        return number == null ? 0D : number.doubleValue();
    }

    private static double toDouble(Object number) {
        return number instanceof Number value ? value.doubleValue() : 0D;
    }

    public static double round4(double value) {
        return Math.round(value * 10000D) / 10000D;
    }

    public static double round6(double value) {
        return Math.round(value * 1000000D) / 1000000D;
    }
}
