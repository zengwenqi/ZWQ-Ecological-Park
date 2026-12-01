package com.agenthub.eval.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.eval.agent.HttpEvalAgentClient;
import com.agenthub.eval.dto.CreateRunRequest;
import com.agenthub.eval.dto.EvalEstimateRequest;
import com.agenthub.eval.dto.EvalRunConfig;
import com.agenthub.eval.entity.EvalCase;
import com.agenthub.eval.entity.EvalDataset;
import com.agenthub.eval.entity.EvalResult;
import com.agenthub.eval.entity.EvalRun;
import com.agenthub.eval.mapper.EvalCaseMapper;
import com.agenthub.eval.mapper.EvalDatasetMapper;
import com.agenthub.eval.mapper.EvalResultMapper;
import com.agenthub.eval.mapper.EvalRunMapper;
import com.agenthub.eval.vo.EvalCompareVO;
import com.agenthub.eval.vo.EvalEstimateVO;
import com.agenthub.eval.vo.EvalReportVO;
import com.agenthub.eval.vo.EvalResultVO;
import com.agenthub.eval.vo.EvalRunVO;
import com.agenthub.eval.vo.ReportFileVO;
import com.agenthub.eval.vo.RetryRunVO;
import com.agenthub.eval.vo.RunStatusVO;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 评测运行管理，接口见 05 §12.6。
 *
 * <p>运行由 {@link EvalRunner} 异步执行；本类负责发起、列表、详情、结果、取消、
 * 重试、报告与对比，权限规则为：普通用户只见自己发起的运行，管理员可见全部。</p>
 */
@Service
public class EvalRunService {

    private static final Logger log = LoggerFactory.getLogger(EvalRunService.class);

    private static final int PAGE_SIZE_MAX = 100;
    private static final int RUN_NAME_MAX = 100;
    private static final int ESTIMATE_PROMPT_TOKENS = 800;
    private static final Set<String> TERMINAL_STATUSES =
            Set.of(EvalRun.STATUS_COMPLETED, EvalRun.STATUS_FAILED, EvalRun.STATUS_CANCELLED);
    private static final Set<String> RUN_STATUSES =
            Set.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING, EvalRun.STATUS_COMPLETED,
                    EvalRun.STATUS_FAILED, EvalRun.STATUS_CANCELLED);
    private static final List<String> METRIC_HEADERS = List.of(
            "caseId", "caseKey", "question", "status", "recall", "mrr", "faithfulness", "relevancy",
            "contextPrecision", "latencyMs", "tokensIn", "tokensOut", "answer", "errorCode", "judgeFailed");

    private final EvalRunMapper runMapper;
    private final EvalResultMapper resultMapper;
    private final EvalCaseMapper caseMapper;
    private final EvalDatasetMapper datasetMapper;
    private final UserMapper userMapper;
    private final ToolAccessService accessService;
    private final EvalRunner evalRunner;
    private final AppProperties properties;
    private final HttpEvalAgentClient agentClient;
    private final ObjectMapper objectMapper;
    private final ModelConfigService modelConfigService;

    public EvalRunService(EvalRunMapper runMapper,
                          EvalResultMapper resultMapper,
                          EvalCaseMapper caseMapper,
                          EvalDatasetMapper datasetMapper,
                          UserMapper userMapper,
                          ToolAccessService accessService,
                          EvalRunner evalRunner,
                          AppProperties properties,
                          HttpEvalAgentClient agentClient,
                          ObjectMapper objectMapper,
                          ModelConfigService modelConfigService) {
        this.runMapper = runMapper;
        this.resultMapper = resultMapper;
        this.caseMapper = caseMapper;
        this.datasetMapper = datasetMapper;
        this.userMapper = userMapper;
        this.accessService = accessService;
        this.evalRunner = evalRunner;
        this.properties = properties;
        this.agentClient = agentClient;
        this.objectMapper = objectMapper;
        this.modelConfigService = modelConfigService;
    }

    /**
     * 评测执行是否委托 Python 智能面；运行与结果均由 Python 落库。
     */
    private boolean remoteExecution() {
        return !properties.agent().mockEnabled();
    }

    /**
     * T-09：发起前预估调用次数与 token 消耗，规则为每条用例 1 次生成 + 1 次评判。
     */
    public EvalEstimateVO estimate(AuthPrincipal principal, EvalEstimateRequest request) {
        accessService.requireAdmin(principal);
        if (request == null || !StringUtils.hasText(request.datasetId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "datasetId 不能为空");
        }
        EvalDataset dataset = datasetMapper.selectById(request.datasetId());
        if (dataset == null) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_NOT_FOUND);
        }
        EvalRunConfig config = EvalConfigValidator.normalize(request.config());
        long caseCount = caseMapper.selectCount(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, dataset.getId()));
        long calls = caseCount * 2;
        long tokens = caseCount * (config.maxTokens() + (long) ESTIMATE_PROMPT_TOKENS);
        return new EvalEstimateVO((int) caseCount, (int) Math.min(Integer.MAX_VALUE, calls), tokens,
                config.maxTokens());
    }

    public EvalRunVO createRun(AuthPrincipal principal, CreateRunRequest request) {
        accessService.requireAdmin(principal);
        EvalDataset dataset = datasetMapper.selectById(request.datasetId());
        if (dataset == null) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_NOT_FOUND);
        }
        long caseCount = caseMapper.selectCount(Wrappers.<EvalCase>lambdaQuery()
                .eq(EvalCase::getDatasetId, dataset.getId()));
        if (caseCount == 0) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_EMPTY, "评测数据集为空，请先导入用例");
        }
        EvalRunConfig config = EvalConfigValidator.normalize(request.config());
        requireNoRunningRun(dataset.getId());
        String name = resolveRunName(request.name(), dataset.getName());

        if (remoteExecution()) {
            EvalRun remoteRun = startRemote(dataset, name, config, principal);
            log.info("评测发起（智能面）runId={} datasetId={} admin={} total={}",
                    remoteRun.getId(), dataset.getId(), principal.userId(), remoteRun.getTotal());
            return toVo(remoteRun, dataset.getName(), nicknameOf(principal.userId()));
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        EvalRun run = new EvalRun();
        run.setId(Ulid.generate());
        run.setDatasetId(dataset.getId());
        run.setName(name);
        run.setStatus(EvalRun.STATUS_PENDING);
        run.setConfigJson(toConfigMap(config));
        run.setTotal((int) caseCount);
        run.setSucceeded(0);
        run.setFailed(0);
        run.setProgress(0);
        run.setCreatedBy(principal.userId());
        run.setCreatedAt(now);
        runMapper.insert(run);

        evalRunner.submit(run.getId(), List.of());
        log.info("评测发起 runId={} datasetId={} admin={} total={}",
                run.getId(), dataset.getId(), principal.userId(), caseCount);
        return toVo(run, dataset.getName(), nicknameOf(principal.userId()));
    }

    /**
     * 智能面模式：由 Python 建运行并调度，Java 回读落库结果，回读失败时用接口返回值兜底。
     */
    private EvalRun startRemote(EvalDataset dataset, String name, EvalRunConfig config, AuthPrincipal principal) {
        String runId = Ulid.generate();
        // 智能面只认模型名，网关与密钥必须随请求下发，否则跨网关模型会被上游直接拒绝
        Map<String, Object> remoteConfig = toConfigMap(config);
        Map<String, Object> runtime = modelRuntime(config.model(), config.judgeModel(), principal.userId());
        if (!runtime.isEmpty()) {
            remoteConfig.put("modelRuntime", runtime);
        }
        HttpEvalAgentClient.RunCreated created = agentClient.createRun(
                runId, dataset.getId(), principal.userId(), name, remoteConfig, null);
        EvalRun stored = runMapper.selectById(runId);
        if (stored != null) {
            return stored;
        }
        EvalRun fallback = new EvalRun();
        fallback.setId(created.runId());
        fallback.setDatasetId(dataset.getId());
        fallback.setName(name);
        fallback.setStatus(created.status());
        fallback.setConfigJson(toConfigMap(config));
        fallback.setTotal(created.total());
        fallback.setSucceeded(0);
        fallback.setFailed(0);
        fallback.setProgress(0);
        fallback.setCreatedBy(principal.userId());
        fallback.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return fallback;
    }

    /**
     * 按模型名解析上游网关参数（含解密后的密钥）。
     *
     * <p>评测请求只透传模型名，若模型与智能面默认上游不匹配会被上游直接拒绝，
     * 因此这里一并下发 baseUrl/apiKey。参数仅随请求传输，不写入运行快照，避免密钥落库。</p>
     */
    private Map<String, Object> modelRuntime(String model, String judgeModel, String userId) {
        Map<String, Object> runtime = new LinkedHashMap<>();
        ModelConfigService.ModelRuntime modelConfig = modelConfigService.runtimeByName(model, userId);
        if (modelConfig != null) {
            runtime.put("baseUrl", modelConfig.baseUrl());
            runtime.put("apiKey", modelConfig.apiKey());
        }
        ModelConfigService.ModelRuntime judgeConfig =
                StringUtils.hasText(judgeModel) && judgeModel.equals(model)
                        ? modelConfig
                        : modelConfigService.runtimeByName(judgeModel, userId);
        if (judgeConfig != null) {
            runtime.put("judgeBaseUrl", judgeConfig.baseUrl());
            runtime.put("judgeApiKey", judgeConfig.apiKey());
        }
        return runtime;
    }

    /** 重跑沿用原运行快照里的模型名，重新解析网关参数后下发。 */
    private Map<String, Object> runtimeOf(EvalRun source, String userId) {
        Map<String, Object> stored = source.getConfigJson() == null ? Map.of() : source.getConfigJson();
        Object model = stored.get("model");
        Object judgeModel = stored.get("judgeModel");
        return modelRuntime(
                model == null ? null : String.valueOf(model),
                judgeModel == null ? null : String.valueOf(judgeModel),
                userId);
    }

    private static String resolveRunName(String requested, String datasetName) {
        return clipName(StringUtils.hasText(requested) ? requested.trim() : datasetName + " 评测");
    }

    private static String clipName(String name) {
        String value = name == null ? "" : name;
        return value.length() > RUN_NAME_MAX ? value.substring(0, RUN_NAME_MAX) : value;
    }

    public PageResult<EvalRunVO> list(AuthPrincipal principal, String datasetId, String status,
                                      int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        boolean admin = accessService.isAdmin(principal.role());

        var query = Wrappers.<EvalRun>lambdaQuery()
                .eq(StringUtils.hasText(datasetId), EvalRun::getDatasetId, datasetId)
                .eq(StringUtils.hasText(status), EvalRun::getStatus, status);
        if (!admin) {
            query.eq(EvalRun::getCreatedBy, principal.userId());
        }
        long total = runMapper.selectCount(query);
        List<EvalRun> rows = runMapper.selectList(query
                .orderByDesc(EvalRun::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        Map<String, String> datasetNames = datasetNames(rows.stream().map(EvalRun::getDatasetId).toList());
        Map<String, String> creatorNames = nicknames(rows.stream().map(EvalRun::getCreatedBy).toList());
        List<EvalRunVO> items = rows.stream()
                .map(run -> toVo(run, datasetNames.getOrDefault(run.getDatasetId(), ""),
                        creatorNames.getOrDefault(run.getCreatedBy(), "")))
                .toList();
        return new PageResult<>(items, total, currentPage, pageSize);
    }

    public EvalRunVO detail(AuthPrincipal principal, String runId) {
        EvalRun run = requireRun(principal, runId);
        return toVo(run, datasetName(run.getDatasetId()), nicknameOf(run.getCreatedBy()));
    }

    public PageResult<EvalResultVO> results(AuthPrincipal principal, String runId, String status,
                                            int page, int size) {
        requireRun(principal, runId);
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<EvalResult>lambdaQuery()
                .eq(EvalResult::getRunId, runId)
                .eq(StringUtils.hasText(status), EvalResult::getStatus, status);
        long total = resultMapper.selectCount(query);
        List<EvalResult> rows = resultMapper.selectList(query
                .orderByAsc(EvalResult::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        Map<String, EvalCase> cases = casesOf(rows.stream().map(EvalResult::getCaseId).toList());
        return new PageResult<>(rows.stream().map(row -> toVo(row, cases.get(row.getCaseId())))
                .toList(), total, currentPage, pageSize);
    }

    public RunStatusVO cancel(AuthPrincipal principal, String runId) {
        EvalRun run = requireRun(principal, runId);
        if (TERMINAL_STATUSES.contains(run.getStatus())) {
            throw new BusinessException(ErrorCode.EVAL_STATE_INVALID, "运行已结束，不能取消");
        }
        if (remoteExecution()) {
            // Python 负责置 cancelled 并保留已完成的结果
            agentClient.cancel(runId);
        } else {
            runMapper.update(null, Wrappers.<EvalRun>lambdaUpdate()
                    .set(EvalRun::getStatus, EvalRun.STATUS_CANCELLED)
                    .set(EvalRun::getFinishedAt, LocalDateTime.now(ZoneOffset.UTC))
                    .eq(EvalRun::getId, runId));
            evalRunner.cancel(runId);
        }
        log.info("评测取消 runId={} operator={}", runId, principal.userId());
        return new RunStatusVO(EvalRun.STATUS_CANCELLED);
    }

    public RetryRunVO retryFailed(AuthPrincipal principal, String runId) {
        accessService.requireAdmin(principal);
        EvalRun source = requireRun(principal, runId);
        List<EvalResult> failedResults = resultMapper.selectList(Wrappers.<EvalResult>lambdaQuery()
                .eq(EvalResult::getRunId, runId)
                .in(EvalResult::getStatus, List.of(EvalResult.STATUS_FAILED, EvalResult.STATUS_JUDGE_FAILED)));
        if (failedResults.isEmpty()) {
            throw new BusinessException(ErrorCode.EVAL_STATE_INVALID, "没有失败的用例可重试");
        }
        long active = runMapper.selectCount(Wrappers.<EvalRun>lambdaQuery()
                .in(EvalRun::getStatus, List.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING)));
        if (active >= EvalRun.MAX_GLOBAL_RUNNING) {
            throw new BusinessException(ErrorCode.EVAL_CONCURRENCY_LIMIT, "当前评测运行数已达上限，请稍后重试");
        }

        if (remoteExecution()) {
            // 新运行由 Python 按失败用例创建并调度，Java 不预建 eval_run 行
            String newRunId = Ulid.generate();
            HttpEvalAgentClient.RetryResult result = agentClient.retryFailed(
                    runId, newRunId, null, runtimeOf(source, principal.userId()));
            log.info("评测重试（智能面）sourceRunId={} newRunId={} cases={}",
                    runId, result.newRunId(), result.total());
            return new RetryRunVO(result.newRunId());
        }

        EvalRun retry = new EvalRun();
        retry.setId(Ulid.generate());
        retry.setDatasetId(source.getDatasetId());
        retry.setName(clipName(source.getName() + " 重试"));
        retry.setStatus(EvalRun.STATUS_PENDING);
        retry.setConfigJson(source.getConfigJson());
        retry.setTotal(failedResults.size());
        retry.setSucceeded(0);
        retry.setFailed(0);
        retry.setProgress(0);
        retry.setCreatedBy(principal.userId());
        retry.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        runMapper.insert(retry);

        evalRunner.submit(retry.getId(), failedResults.stream().map(EvalResult::getCaseId).toList());
        log.info("评测重试 sourceRunId={} newRunId={} cases={}",
                runId, retry.getId(), failedResults.size());
        return new RetryRunVO(retry.getId());
    }

    public EvalReportVO reportJson(AuthPrincipal principal, String runId) {
        EvalRun run = requireRun(principal, runId);
        List<EvalResult> rows = resultMapper.selectList(Wrappers.<EvalResult>lambdaQuery()
                .eq(EvalResult::getRunId, runId)
                .orderByAsc(EvalResult::getCreatedAt));
        Map<String, EvalCase> cases = casesOf(rows.stream().map(EvalResult::getCaseId).toList());
        EvalRunVO runVo = toVo(run, datasetName(run.getDatasetId()), nicknameOf(run.getCreatedBy()));
        return new EvalReportVO(runVo,
                rows.stream().map(row -> toVo(row, cases.get(row.getCaseId()))).toList());
    }

    /**
     * 生成 CSV/Markdown 报告文件；格式非法返回 60007。
     */
    public ReportFileVO reportFile(AuthPrincipal principal, String runId, String format) {
        if (!"csv".equalsIgnoreCase(format) && !"md".equalsIgnoreCase(format)) {
            throw new BusinessException(ErrorCode.EVAL_CONFIG_INVALID, "报告格式仅支持 json、csv 或 md");
        }
        EvalReportVO report = reportJson(principal, runId);
        if ("csv".equalsIgnoreCase(format)) {
            return new ReportFileVO("eval-report-" + runId + ".csv",
                    "text/csv;charset=UTF-8", csvReport(report));
        }
        return new ReportFileVO("eval-report-" + runId + ".md",
                "text/markdown;charset=UTF-8", markdownReport(report));
    }

    public EvalCompareVO compare(AuthPrincipal principal, String baseRunId, String targetRunId) {
        EvalRun baseRun = requireRun(principal, baseRunId);
        EvalRun targetRun = requireRun(principal, targetRunId);
        List<EvalResult> baseResults = resultsOf(baseRun.getId());
        List<EvalResult> targetResults = resultsOf(targetRun.getId());
        Map<String, String> caseKeys = new HashMap<>();
        for (EvalCase item : casesOf(collectCaseIds(baseResults, targetResults)).values()) {
            caseKeys.put(item.getId(), item.getCaseKey());
        }
        return EvalMetricsCalculator.compare(baseResults, targetResults, caseKeys);
    }

    private List<EvalResult> resultsOf(String runId) {
        return resultMapper.selectList(Wrappers.<EvalResult>lambdaQuery()
                .eq(EvalResult::getRunId, runId));
    }

    private static List<String> collectCaseIds(List<EvalResult> base, List<EvalResult> target) {
        return java.util.stream.Stream.concat(base.stream(), target.stream())
                .map(EvalResult::getCaseId)
                .distinct()
                .toList();
    }

    private EvalRun requireRun(AuthPrincipal principal, String runId) {
        EvalRun run = runMapper.selectById(runId);
        if (run == null) {
            throw new BusinessException(ErrorCode.EVAL_RUN_NOT_FOUND);
        }
        if (!accessService.isAdmin(principal.role())
                && !principal.userId().equals(run.getCreatedBy())) {
            throw new BusinessException(ErrorCode.EVAL_RUN_NOT_FOUND);
        }
        return run;
    }

    private void requireNoRunningRun(String datasetId) {
        long datasetRunning = runMapper.selectCount(Wrappers.<EvalRun>lambdaQuery()
                .eq(EvalRun::getDatasetId, datasetId)
                .in(EvalRun::getStatus, List.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING)));
        if (datasetRunning > 0) {
            throw new BusinessException(ErrorCode.EVAL_DATASET_RUNNING);
        }
        long globalRunning = runMapper.selectCount(Wrappers.<EvalRun>lambdaQuery()
                .in(EvalRun::getStatus, List.of(EvalRun.STATUS_PENDING, EvalRun.STATUS_RUNNING)));
        if (globalRunning >= EvalRun.MAX_GLOBAL_RUNNING) {
            throw new BusinessException(ErrorCode.EVAL_CONCURRENCY_LIMIT, "当前评测运行数已达上限，请稍后重试");
        }
    }

    private Map<String, Object> toConfigMap(EvalRunConfig config) {
        return objectMapper.convertValue(config, new TypeReference<LinkedHashMap<String, Object>>() {
        });
    }

    private Map<String, EvalCase> casesOf(List<String> caseIds) {
        if (caseIds.isEmpty()) {
            return Map.of();
        }
        List<String> distinct = caseIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return caseMapper.selectBatchIds(distinct).stream()
                .collect(Collectors.toMap(EvalCase::getId, item -> item, (a, b) -> a));
    }

    private Map<String, String> datasetNames(List<String> datasetIds) {
        List<String> distinct = datasetIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return datasetMapper.selectBatchIds(distinct).stream()
                .collect(Collectors.toMap(EvalDataset::getId,
                        dataset -> dataset.getName() == null ? "" : dataset.getName(), (a, b) -> a));
    }

    private Map<String, String> nicknames(List<String> userIds) {
        List<String> distinct = userIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(distinct).stream()
                .collect(Collectors.toMap(User::getId,
                        user -> user.getNickname() == null ? "" : user.getNickname(), (a, b) -> a));
    }

    private String datasetName(String datasetId) {
        EvalDataset dataset = datasetMapper.selectById(datasetId);
        return dataset == null || dataset.getName() == null ? "" : dataset.getName();
    }

    private String nicknameOf(String userId) {
        User user = StringUtils.hasText(userId) ? userMapper.selectById(userId) : null;
        return user == null || user.getNickname() == null ? "" : user.getNickname();
    }

    private EvalRunVO toVo(EvalRun run, String datasetName, String creatorName) {
        return new EvalRunVO(run.getId(), run.getDatasetId(), datasetName, run.getName(), run.getStatus(),
                run.getMetricsJson(), value(run.getTotal()), value(run.getSucceeded()), value(run.getFailed()),
                value(run.getProgress()), run.getErrorMessage(), run.getCreatedBy(), creatorName,
                toMillis(run.getStartedAt()), toMillis(run.getFinishedAt()), toMillis(run.getCreatedAt()));
    }

    private EvalResultVO toVo(EvalResult row, EvalCase item) {
        return new EvalResultVO(row.getCaseId(),
                item == null ? "" : item.getCaseKey(),
                item == null ? "" : item.getQuestion(),
                row.getStatus(),
                decimal(row.getRecall()), decimal(row.getMrr()), decimal(row.getFaithfulness()),
                decimal(row.getRelevancy()), decimal(row.getContextPrecision()),
                value(row.getLatencyMs()), value(row.getTokensIn()), value(row.getTokensOut()),
                row.getAnswer(), row.getErrorCode(), Boolean.TRUE.equals(row.getJudgeFailed()));
    }

    private byte[] csvReport(EvalReportVO report) {
        StringBuilder builder = new StringBuilder("\uFEFF");
        builder.append(String.join(",", METRIC_HEADERS)).append('\n');
        for (EvalResultVO row : report.results()) {
            builder.append(csv(row.caseId())).append(',')
                    .append(csv(row.caseKey())).append(',')
                    .append(csv(row.question())).append(',')
                    .append(csv(row.status())).append(',')
                    .append(number(row.recall())).append(',')
                    .append(number(row.mrr())).append(',')
                    .append(number(row.faithfulness())).append(',')
                    .append(number(row.relevancy())).append(',')
                    .append(number(row.contextPrecision())).append(',')
                    .append(row.latencyMs()).append(',')
                    .append(row.tokensIn()).append(',')
                    .append(row.tokensOut()).append(',')
                    .append(csv(row.answer())).append(',')
                    .append(csv(row.errorCode())).append(',')
                    .append(row.judgeFailed()).append('\n');
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private byte[] markdownReport(EvalReportVO report) {
        EvalRunVO run = report.run();
        Map<String, Object> metrics = run.metrics() == null ? Map.of() : run.metrics();
        StringBuilder builder = new StringBuilder();
        builder.append("# 评测报告：").append(run.name()).append("\n\n");
        builder.append("- 运行：").append(run.id()).append('\n');
        builder.append("- 数据集：").append(run.datasetName()).append('\n');
        builder.append("- 状态：").append(run.status()).append('\n');
        builder.append("- 用例：共 ").append(run.total())
                .append("，成功 ").append(run.succeeded())
                .append("，失败 ").append(run.failed()).append('\n');
        builder.append("- 指标：recall=").append(metrics.getOrDefault("recall", 0D))
                .append("，mrr=").append(metrics.getOrDefault("mrr", 0D))
                .append("，faithfulness=").append(metrics.getOrDefault("faithfulness", 0D))
                .append("，relevancy=").append(metrics.getOrDefault("relevancy", 0D))
                .append("，contextPrecision=").append(metrics.getOrDefault("contextPrecision", 0D))
                .append("\n\n");
        builder.append("| caseKey | 状态 | recall | faithfulness | 耗时(ms) |\n");
        builder.append("| --- | --- | --- | --- | --- |\n");
        for (EvalResultVO row : report.results()) {
            builder.append("| ").append(safeCell(row.caseKey()))
                    .append(" | ").append(safeCell(row.status()))
                    .append(" | ").append(number(row.recall()))
                    .append(" | ").append(number(row.faithfulness()))
                    .append(" | ").append(row.latencyMs()).append(" |\n");
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        boolean quoted = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        String escaped = value.replace("\"", "\"\"");
        return quoted ? "\"" + escaped + "\"" : escaped;
    }

    private static String number(Double value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String safeCell(String value) {
        return value == null ? "" : value.replace("|", "\\|").replace("\n", " ");
    }

    private static Double decimal(java.math.BigDecimal value) {
        return value == null ? null : value.doubleValue();
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static Long toMillis(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    static boolean isKnownStatus(String status) {
        return RUN_STATUSES.contains(status);
    }
}
