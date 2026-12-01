package com.agenthub.eval.service;

import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.eval.dto.EvalRunConfig;
import com.agenthub.eval.entity.EvalCase;
import com.agenthub.eval.entity.EvalResult;
import com.agenthub.eval.entity.EvalRun;
import com.agenthub.eval.mapper.EvalCaseMapper;
import com.agenthub.eval.mapper.EvalResultMapper;
import com.agenthub.eval.mapper.EvalRunMapper;
import com.agenthub.notification.NotificationService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * 本地 Mock 评测执行器，契约见 05 §12.6。
 *
 * <p>不依赖 Python judge：指标由 {@code caseKey + seed} 的确定哈希生成，
 * 同一用例重复运行结果稳定，便于前端与接口联调。逐用例写入结果并更新进度，
 * 取消时保留已写入的结果；服务重启遗留的 pending/running 运行标记为失败。</p>
 */
@Service
public class EvalRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    private static final int CASE_SLEEP_MS = 40;
    private static final int ANSWER_MAX = 400;
    private static final int ERROR_MESSAGE_MAX = 500;
    private static final int DEFAULT_SEED = 42;

    private final EvalRunMapper runMapper;
    private final EvalCaseMapper caseMapper;
    private final EvalResultMapper resultMapper;
    private final ObjectMapper objectMapper;
    private final ExecutorService evalExecutor;
    private final NotificationService notificationService;
    private final AppProperties properties;

    private final Map<String, Future<?>> running = new ConcurrentHashMap<>();
    private final Map<String, List<String>> pendingCaseIds = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();

    public EvalRunner(EvalRunMapper runMapper,
                      EvalCaseMapper caseMapper,
                      EvalResultMapper resultMapper,
                      ObjectMapper objectMapper,
                      @Qualifier("evalExecutor") ExecutorService evalExecutor,
                      NotificationService notificationService,
                      AppProperties properties) {
        this.runMapper = runMapper;
        this.caseMapper = caseMapper;
        this.resultMapper = resultMapper;
        this.objectMapper = objectMapper;
        this.evalExecutor = evalExecutor;
        this.notificationService = notificationService;
        this.properties = properties;
    }

    /**
     * 提交后台执行；{@code caseIds} 为空表示按数据集全部用例执行（重试时只传失败用例）。
     */
    public void submit(String runId, List<String> caseIds) {
        cancelled.remove(runId);
        if (caseIds != null && !caseIds.isEmpty()) {
            pendingCaseIds.put(runId, List.copyOf(caseIds));
        }
        running.put(runId, evalExecutor.submit(() -> execute(runId)));
    }

    /**
     * 中断执行；运行状态由调用方先置为 cancelled，已写入的结果保留。
     */
    public void cancel(String runId) {
        cancelled.add(runId);
        Future<?> future = running.remove(runId);
        if (future != null) {
            future.cancel(true);
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.agent().mockEnabled()) {
            // 智能面模式下运行由 Python 托管，Java 重启不能把仍在执行的任务标记失败
            log.info("评测启动恢复：远程执行模式，跳过");
            return;
        }
        try {
            int recovered = runMapper.update(null, Wrappers.<EvalRun>lambdaUpdate()
                    .set(EvalRun::getStatus, EvalRun.STATUS_FAILED)
                    .set(EvalRun::getErrorMessage, "服务重启，运行已中断")
                    .set(EvalRun::getFinishedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .in(EvalRun::getStatus, List.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING)));
            if (recovered > 0) {
                log.warn("评测启动恢复：{} 个运行标记失败", recovered);
            }
        } catch (RuntimeException ex) {
            log.warn("评测启动恢复失败，本轮跳过", ex);
        }
    }

    private void execute(String runId) {
        try {
            EvalRun run = runMapper.selectById(runId);
            if (run == null || EvalRun.STATUS_CANCELLED.equals(run.getStatus())) {
                return;
            }
            EvalRunConfig config = objectMapper.convertValue(run.getConfigJson(), EvalRunConfig.class);
            int seed = config.seed() == null ? DEFAULT_SEED : config.seed();
            List<EvalCase> cases = resolveCases(run);
            if (cases.isEmpty()) {
                markFailed(runId, "评测数据集为空");
                return;
            }
            runMapper.update(null, Wrappers.<EvalRun>lambdaUpdate()
                    .set(EvalRun::getStatus, EvalRun.STATUS_RUNNING)
                    .set(EvalRun::getStartedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .eq(EvalRun::getId, runId));

            List<EvalResult> results = new java.util.ArrayList<>(cases.size());
            int succeeded = 0;
            int failed = 0;
            for (int index = 0; index < cases.size(); index++) {
                if (cancelled.contains(runId) || Thread.currentThread().isInterrupted()) {
                    log.info("评测已取消 runId={} 已写入 {} 条", runId, results.size());
                    return;
                }
                EvalResult result = simulate(runId, cases.get(index), seed);
                resultMapper.insert(result);
                results.add(result);
                succeeded++;
                int progress = (int) Math.round((index + 1) * 100D / cases.size());
                updateProgress(runId, progress, succeeded, failed);
                Thread.sleep(CASE_SLEEP_MS);
            }
            finish(runId, results, succeeded, failed);
            log.info("评测完成 runId={} total={} succeeded={}", runId, cases.size(), succeeded);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.info("评测线程被中断 runId={}", runId);
        } catch (RuntimeException ex) {
            log.warn("评测执行失败 runId={}", runId, ex);
            markFailed(runId, ex.getMessage() == null ? "评测执行失败" : ex.getMessage());
        } finally {
            running.remove(runId);
            pendingCaseIds.remove(runId);
            cancelled.remove(runId);
        }
    }

    private List<EvalCase> resolveCases(EvalRun run) {
        List<String> caseIds = pendingCaseIds.get(run.getId());
        if (caseIds == null || caseIds.isEmpty()) {
            return caseMapper.selectList(Wrappers.<EvalCase>lambdaQuery()
                    .eq(EvalCase::getDatasetId, run.getDatasetId())
                    .orderByAsc(EvalCase::getCaseKey));
        }
        List<EvalCase> rows = caseMapper.selectBatchIds(caseIds);
        return rows.stream()
                .sorted(java.util.Comparator.comparing(EvalCase::getCaseKey))
                .collect(Collectors.toList());
    }

    private EvalResult simulate(String runId, EvalCase item, int seed) {
        String caseKey = item.getCaseKey() == null ? item.getId() : item.getCaseKey();
        EvalResult result = new EvalResult();
        result.setId(Ulid.generate());
        result.setRunId(runId);
        result.setCaseId(item.getId());
        result.setStatus(EvalResult.STATUS_SUCCESS);
        result.setRetrievedJson(item.getRelevantChunkIdsJson() == null
                ? List.of() : new ArrayList<>(item.getRelevantChunkIdsJson()));
        result.setAnswer(mockAnswer(item.getGroundTruth()));
        result.setCitationsJson(item.getRelevantChunkIdsJson() == null
                ? List.of() : new ArrayList<>(item.getRelevantChunkIdsJson()));
        result.setRecall(metric(EvalMetricsCalculator.mockMetric(caseKey, seed, "recall", 0.60, 1.00)));
        result.setMrr(metric(EvalMetricsCalculator.mockMetric(caseKey, seed, "mrr", 0.60, 1.00)));
        result.setFaithfulness(metric(EvalMetricsCalculator.mockMetric(caseKey, seed, "faithfulness", 0.60, 1.00)));
        result.setRelevancy(metric(EvalMetricsCalculator.mockMetric(caseKey, seed, "relevancy", 0.60, 1.00)));
        result.setContextPrecision(metric(
                EvalMetricsCalculator.mockMetric(caseKey, seed, "contextPrecision", 0.60, 1.00)));
        result.setLatencyMs(EvalMetricsCalculator.mockInt(caseKey, seed, "latency", 600, 3000));
        result.setFirstTokenMs(EvalMetricsCalculator.mockInt(caseKey, seed, "firstToken", 300, 1500));
        result.setTokensIn(EvalMetricsCalculator.mockInt(caseKey, seed, "tokensIn", 200, 900));
        result.setTokensOut(EvalMetricsCalculator.mockInt(caseKey, seed, "tokensOut", 80, 400));
        result.setJudgeFailed(false);
        result.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return result;
    }

    private static String mockAnswer(String groundTruth) {
        String truth = groundTruth == null ? "" : groundTruth;
        String clipped = truth.length() > ANSWER_MAX ? truth.substring(0, ANSWER_MAX) : truth;
        return clipped + "（本地模拟答案）";
    }

    private static BigDecimal metric(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP);
    }

    private void updateProgress(String runId, int progress, int succeeded, int failed) {
        runMapper.update(null, Wrappers.<EvalRun>lambdaUpdate()
                .set(EvalRun::getProgress, progress)
                .set(EvalRun::getSucceeded, succeeded)
                .set(EvalRun::getFailed, failed)
                .eq(EvalRun::getId, runId));
    }

    private void finish(String runId, List<EvalResult> results, int succeeded, int failed) {
        EvalRun patch = new EvalRun();
        patch.setId(runId);
        patch.setStatus(EvalRun.STATUS_COMPLETED);
        patch.setMetricsJson(EvalMetricsCalculator.aggregate(results));
        patch.setProgress(100);
        patch.setSucceeded(succeeded);
        patch.setFailed(failed);
        patch.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        runMapper.updateById(patch);
        notifyCompleted(runId, succeeded, failed);
    }

    private void notifyCompleted(String runId, int succeeded, int failed) {
        try {
            EvalRun run = runMapper.selectById(runId);
            if (run == null || !StringUtils.hasText(run.getCreatedBy())) {
                return;
            }
            int total = run.getTotal() == null ? succeeded + failed : run.getTotal();
            notificationService.notifyEvalCompleted(run.getCreatedBy(), runId, total, succeeded, failed);
        } catch (RuntimeException ex) {
            log.debug("评测完成通知写入失败 runId={}", runId);
        }
    }

    private void markFailed(String runId, String message) {
        String error = !StringUtils.hasText(message) ? "评测执行失败" : message.trim();
        if (error.length() > ERROR_MESSAGE_MAX) {
            error = error.substring(0, ERROR_MESSAGE_MAX);
        }
        runMapper.update(null, Wrappers.<EvalRun>lambdaUpdate()
                .set(EvalRun::getStatus, EvalRun.STATUS_FAILED)
                .set(EvalRun::getErrorMessage, error)
                .set(EvalRun::getFinishedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(EvalRun::getId, runId));
    }
}
