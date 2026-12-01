package com.agenthub.dashboard.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.dashboard.vo.CostTrendVO;
import com.agenthub.dashboard.vo.DashboardOverviewVO;
import com.agenthub.dashboard.vo.EvalTrendVO;
import com.agenthub.dashboard.vo.ToolUsageVO;
import com.agenthub.dashboard.vo.UsageTrendVO;
import com.agenthub.eval.entity.EvalRun;
import com.agenthub.eval.mapper.EvalRunMapper;
import com.agenthub.eval.service.EvalMetricsCalculator;
import com.agenthub.tool.service.ToolAccessService;
import com.agenthub.usage.service.UsageDailyService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 数据看板，接口见 05 §12.8。
 *
 * <p>概览与成本读 {@code usage_daily} 汇总，延迟百分位仍回源 {@code message_version}。
 * 日期维度按东八区切分；普通用户强制只统计本人，管理员传 {@code scope=global} 查看全量。</p>
 */
@Service
public class DashboardService {

    private static final int DEFAULT_RANGE_DAYS = 7;
    private static final int TOP_USER_LIMIT = 10;
    private static final int TOP_FAILURE_LIMIT = 10;
    private static final String EAST8 = "+08:00";
    private static final java.time.ZoneOffset EAST8_ZONE = java.time.ZoneOffset.ofHours(8);

    private static final String VERSION_FROM =
            " FROM message_version mv JOIN message m ON mv.message_id = m.id "
                    + "WHERE m.role = 'assistant' AND m.deleted = 0 "
                    + "AND mv.created_at >= ? AND mv.created_at <= ?";

    private final JdbcTemplate jdbcTemplate;
    private final ToolAccessService accessService;
    private final EvalRunMapper runMapper;
    private final UsageDailyService usageDailyService;
    private final DashboardCache dashboardCache;

    public DashboardService(JdbcTemplate jdbcTemplate,
                            ToolAccessService accessService,
                            EvalRunMapper runMapper,
                            UsageDailyService usageDailyService,
                            DashboardCache dashboardCache) {
        this.jdbcTemplate = jdbcTemplate;
        this.accessService = accessService;
        this.runMapper = runMapper;
        this.usageDailyService = usageDailyService;
        this.dashboardCache = dashboardCache;
    }

    public DashboardOverviewVO overview(AuthPrincipal principal, Long from, Long to, String scope) {
        Range range = range(from, to);
        String userId = scopeUserId(principal, scope);
        String cacheKey = "overview:" + (userId == null ? "global" : userId) + ":"
                + range.start() + ":" + range.end();
        DashboardOverviewVO cached = dashboardCache.get(cacheKey, DashboardOverviewVO.class);
        if (cached != null) {
            return cached;
        }

        UsageDailyService.UsageSummary summary = usageDailyService.summary(
                east8Date(range.start()), east8Date(range.end().minusNanos(1)), userId);
        long requests = summary.requests();
        long success = summary.success();
        List<Integer> firstTokens = firstTokens(range, userId);
        long totalTokens = summary.totalTokens();
        double cost = round6(summary.costValue());
        int activeUsers = summary.activeUsers();
        long toolCalls = toolCalls(range, userId);
        long todayTokens = usageDailyService.todayTokens(userId);
        long quota = dailyQuota(userId);
        double quotaUsedRatio = quota <= 0 ? 0D : round3((double) todayTokens / quota);

        DashboardOverviewVO result = new DashboardOverviewVO(requests,
                requests == 0 ? 0D : round3((double) success / requests),
                mean(firstTokens),
                percentile(firstTokens, 95),
                totalTokens,
                cost,
                activeUsers,
                toolCalls,
                quotaUsedRatio);
        dashboardCache.put(cacheKey, result);
        return result;
    }

    public UsageTrendVO usage(AuthPrincipal principal, Long from, Long to,
                              String route, String model, String granularity) {
        Range range = range(from, to);
        String userId = scopeUserId(principal, null);
        StringBuilder sql = new StringBuilder("SELECT DATE_FORMAT(CONVERT_TZ(mv.created_at,'+00:00','")
                .append(EAST8).append("'),'%Y-%m-%d') AS stat_date, mv.route, mv.first_token_ms, ")
                .append("mv.latency_ms, m.status")
                .append(VERSION_FROM);
        List<Object> params = new ArrayList<>(List.of(range.start(), range.end()));
        if (userId != null) {
            sql.append(" AND m.user_id = ?");
            params.add(userId);
        }
        if (StringUtils.hasText(route)) {
            sql.append(" AND mv.route = ?");
            params.add(route.trim());
        }
        if (StringUtils.hasText(model)) {
            sql.append(" AND mv.model = ?");
            params.add(model.trim());
        }
        List<UsageRow> rows = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new UsageRow(
                rs.getString("stat_date"),
                rs.getString("route"),
                (Integer) rs.getObject("first_token_ms"),
                (Integer) rs.getObject("latency_ms"),
                rs.getString("status")), params.toArray());

        Map<String, UsageAccumulator> grouped = new TreeMap<>();
        for (UsageRow row : rows) {
            String key = row.date() + "|" + row.route();
            grouped.computeIfAbsent(key, ignored -> new UsageAccumulator(row.date(), row.route()))
                    .add(row);
        }
        List<UsageTrendVO.UsageItemVO> items = grouped.values().stream()
                .map(UsageAccumulator::toVo)
                .toList();
        return new UsageTrendVO(items);
    }

    public CostTrendVO cost(AuthPrincipal principal, Long from, Long to, String model, String user) {
        Range range = range(from, to);
        String userId = scopeUserId(principal, null);
        if (userId == null && StringUtils.hasText(user)) {
            userId = user.trim();
        }
        String modelFilter = StringUtils.hasText(model) ? model.trim() : null;
        List<CostTrendVO.CostItemVO> items = usageDailyService.costItems(
                        east8Date(range.start()), east8Date(range.end().minusNanos(1)),
                        userId, modelFilter).stream()
                .map(item -> new CostTrendVO.CostItemVO(item.date(), item.model(),
                        item.inputTokens(), item.outputTokens(), round6(item.cost())))
                .toList();
        double total = round6(items.stream().mapToDouble(CostTrendVO.CostItemVO::cost).sum());
        List<CostTrendVO.CostUserVO> users = topCostUsers(
                east8Date(range.start()), east8Date(range.end().minusNanos(1)), userId);
        return new CostTrendVO(items, total, users);
    }

    public ToolUsageVO tools(AuthPrincipal principal, Long from, Long to, String serverId, String toolName) {
        Range range = range(from, to);
        String userId = scopeUserId(principal, null);
        StringBuilder sql = new StringBuilder(
                "SELECT tool_name, status, duration_ms FROM tool_call_log WHERE created_at >= ? AND created_at <= ?");
        List<Object> params = new ArrayList<>(List.of(range.start(), range.end()));
        if (userId != null) {
            sql.append(" AND user_id = ?");
            params.add(userId);
        }
        if (StringUtils.hasText(serverId)) {
            sql.append(" AND server_id = ?");
            params.add(serverId.trim());
        }
        if (StringUtils.hasText(toolName)) {
            sql.append(" AND tool_name LIKE ?");
            params.add("%" + toolName.trim() + "%");
        }
        List<ToolRow> rows = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new ToolRow(
                rs.getString("tool_name"),
                rs.getString("status"),
                (Integer) rs.getObject("duration_ms")), params.toArray());

        Map<String, ToolAccumulator> grouped = new TreeMap<>();
        for (ToolRow row : rows) {
            grouped.computeIfAbsent(row.toolName() == null ? "" : row.toolName(),
                    ignored -> new ToolAccumulator(row.toolName() == null ? "" : row.toolName())).add(row);
        }
        List<ToolUsageVO.ToolFailureVO> failures = toolFailures(range, userId, serverId, toolName);
        return new ToolUsageVO(grouped.values().stream().map(ToolAccumulator::toVo).toList(), failures);
    }

    public EvalTrendVO evalTrend(AuthPrincipal principal, int limit, String datasetId) {
        int size = Math.min(Math.max(1, limit), 20);
        var query = Wrappers.<EvalRun>lambdaQuery()
                .eq(EvalRun::getStatus, EvalRun.STATUS_COMPLETED);
        if (!accessService.isAdmin(principal.role())) {
            query.eq(EvalRun::getCreatedBy, principal.userId());
        }
        if (StringUtils.hasText(datasetId)) {
            query.eq(EvalRun::getDatasetId, datasetId.trim());
        }
        List<EvalRun> runs = runMapper.selectList(query
                .orderByDesc(EvalRun::getCreatedAt)
                .last("LIMIT " + size));
        List<EvalTrendVO.EvalTrendItemVO> items = runs.stream().map(run -> {
            Map<String, Object> metrics = run.getMetricsJson() == null ? Map.of() : run.getMetricsJson();
            Map<String, Object> trend = new LinkedHashMap<>();
            for (String name : List.of("recall", "mrr", "faithfulness", "relevancy")) {
                trend.put(name, metrics.getOrDefault(name, 0D));
            }
            return new EvalTrendVO.EvalTrendItemVO(run.getId(),
                    run.getName() == null ? "" : run.getName(),
                    run.getCreatedAt() == null ? 0L : run.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                    trend);
        }).toList();
        return new EvalTrendVO(items);
    }

    /**
     * 导出 CSV：UTF-8 BOM，字段含逗号/引号/换行时按 RFC 4180 转义。
     */
    public byte[] export(AuthPrincipal principal, String type, Long from, Long to) {
        StringBuilder builder = new StringBuilder("\uFEFF");
        if ("usage".equalsIgnoreCase(type)) {
            builder.append("date,route,requests,successRate,firstTokenP50,firstTokenP95,durationP95\n");
            for (UsageTrendVO.UsageItemVO item : usage(principal, from, to, null, null, "day").items()) {
                builder.append(csv(item.date())).append(',')
                        .append(csv(item.route())).append(',')
                        .append(item.requests()).append(',')
                        .append(item.successRate()).append(',')
                        .append(item.firstTokenP50()).append(',')
                        .append(item.firstTokenP95()).append(',')
                        .append(item.durationP95()).append('\n');
            }
        } else if ("cost".equalsIgnoreCase(type)) {
            builder.append("date,model,inputTokens,outputTokens,cost\n");
            for (CostTrendVO.CostItemVO item : cost(principal, from, to, null, null).items()) {
                builder.append(csv(item.date())).append(',')
                        .append(csv(item.model())).append(',')
                        .append(item.inputTokens()).append(',')
                        .append(item.outputTokens()).append(',')
                        .append(item.cost()).append('\n');
            }
        } else if ("tools".equalsIgnoreCase(type)) {
            builder.append("toolName,calls,successRate,p95DurationMs\n");
            for (ToolUsageVO.ToolUsageItemVO item : tools(principal, from, to, null, null).items()) {
                builder.append(csv(item.toolName())).append(',')
                        .append(item.calls()).append(',')
                        .append(item.successRate()).append(',')
                        .append(item.p95DurationMs()).append('\n');
            }
        } else {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "导出类型仅支持 usage、cost、tools");
        }
        return builder.toString().getBytes(StandardCharsets.UTF_8);
    }

    private long toolCalls(Range range, String userId) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM tool_call_log WHERE created_at >= ? AND created_at <= ?");
        List<Object> params = new ArrayList<>(List.of(range.start(), range.end()));
        if (userId != null) {
            sql.append(" AND user_id = ?");
            params.add(userId);
        }
        Long value = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return value == null ? 0L : value;
    }

    /**
     * 区间内成本最高的用户，管理员全局范围下取 Top10，普通用户仅本人。
     */
    private List<CostTrendVO.CostUserVO> topCostUsers(LocalDate from, LocalDate to, String userId) {
        StringBuilder sql = new StringBuilder(
                "SELECT ud.user_id AS user_id, "
                        + "COALESCE(NULLIF(u.nickname, ''), u.username, ud.user_id) AS user_name, "
                        + "COALESCE(SUM(ud.input_tokens + ud.output_tokens), 0) AS tokens, "
                        + "COALESCE(SUM(ud.cost_amount), 0) AS cost "
                        + "FROM usage_daily ud LEFT JOIN `user` u ON u.id = ud.user_id "
                        + "WHERE ud.stat_date BETWEEN ? AND ?");
        List<Object> params = new ArrayList<>(List.of(from, to));
        if (userId != null) {
            sql.append(" AND ud.user_id = ?");
            params.add(userId);
        }
        sql.append(" GROUP BY ud.user_id, u.nickname, u.username")
                .append(" ORDER BY cost DESC LIMIT ").append(TOP_USER_LIMIT);
        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new CostTrendVO.CostUserVO(
                rs.getString("user_id"),
                rs.getString("user_name"),
                rs.getLong("tokens"),
                round6(rs.getDouble("cost"))), params.toArray());
    }

    /**
     * 失败原因分布，优先按错误码归类，无错误码时回退调用状态。
     */
    private List<ToolUsageVO.ToolFailureVO> toolFailures(Range range, String userId,
                                                         String serverId, String toolName) {
        StringBuilder sql = new StringBuilder(
                "SELECT status, error_code, COUNT(*) AS call_count FROM tool_call_log "
                        + "WHERE created_at >= ? AND created_at <= ? AND status <> 'success'");
        List<Object> params = new ArrayList<>(List.of(range.start(), range.end()));
        if (userId != null) {
            sql.append(" AND user_id = ?");
            params.add(userId);
        }
        if (StringUtils.hasText(serverId)) {
            sql.append(" AND server_id = ?");
            params.add(serverId.trim());
        }
        if (StringUtils.hasText(toolName)) {
            sql.append(" AND tool_name LIKE ?");
            params.add("%" + toolName.trim() + "%");
        }
        sql.append(" GROUP BY status, error_code");
        Map<String, Long> merged = new LinkedHashMap<>();
        jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
            String reason = failureReason(rs.getString("error_code"), rs.getString("status"));
            merged.merge(reason, rs.getLong("call_count"), Long::sum);
            return null;
        }, params.toArray());
        return merged.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(TOP_FAILURE_LIMIT)
                .map(entry -> new ToolUsageVO.ToolFailureVO(entry.getKey(), entry.getValue()))
                .toList();
    }

    static String failureReason(String errorCode, String status) {
        if (StringUtils.hasText(errorCode)) {
            return switch (errorCode.trim()) {
                case "40001" -> "工具调用超时";
                case "40002" -> "工具未授权";
                case "40003" -> "工具地址不安全";
                case "40004" -> "参数校验失败";
                case "40005" -> "MCP 服务不可用";
                case "40006" -> "工具不存在";
                case "40007" -> "调用次数超限";
                case "40008" -> "工具执行失败";
                case "40009" -> "MCP 配置无效";
                default -> "错误码 " + errorCode.trim();
            };
        }
        if ("timeout".equalsIgnoreCase(status)) {
            return "工具调用超时";
        }
        if ("failed".equalsIgnoreCase(status)) {
            return "工具执行失败";
        }
        if ("cancelled".equalsIgnoreCase(status)) {
            return "调用已取消";
        }
        return "其他失败";
    }

    /**
     * 首 token 延迟百分位仍按明细计算，汇总表不保留分布信息。
     */
    private List<Integer> firstTokens(Range range, String userId) {
        StringBuilder sql = new StringBuilder("SELECT mv.first_token_ms").append(VERSION_FROM);
        List<Object> params = new ArrayList<>(List.of(range.start(), range.end()));
        if (userId != null) {
            sql.append(" AND m.user_id = ?");
            params.add(userId);
        }
        return jdbcTemplate.query(sql.toString(),
                (rs, rowNum) -> (Integer) rs.getObject("first_token_ms"), params.toArray());
    }

    private long dailyQuota(String userId) {
        String sql = userId == null
                ? "SELECT COALESCE(SUM(daily_token_quota),0) FROM `user` WHERE deleted = 0"
                : "SELECT COALESCE(SUM(daily_token_quota),0) FROM `user` WHERE deleted = 0 AND id = ?";
        Long value = userId == null
                ? jdbcTemplate.queryForObject(sql, Long.class)
                : jdbcTemplate.queryForObject(sql, Long.class, userId);
        return value == null ? 0L : value;
    }

    /**
     * 非管理员强制只看本人；管理员仅在 scope=global 时放开全量。
     */
    private String scopeUserId(AuthPrincipal principal, String scope) {
        if (accessService.isAdmin(principal.role()) && "global".equalsIgnoreCase(scope)) {
            return null;
        }
        return principal.userId();
    }

    private static Range range(Long from, Long to) {
        LocalDateTime end = to == null ? LocalDateTime.now(ZoneOffset.UTC) : toUtc(to);
        LocalDateTime start = from == null ? end.minusDays(DEFAULT_RANGE_DAYS) : toUtc(from);
        return new Range(start, end);
    }

    private static LocalDateTime toUtc(Long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    /**
     * 东八区统计日，与 {@code usage_daily.stat_date} 口径一致。
     */
    private static LocalDate east8Date(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(EAST8_ZONE).toLocalDate();
    }

    private static long mean(List<Integer> values) {
        return values.isEmpty() ? 0L
                : Math.round(values.stream().mapToLong(Integer::longValue).average().orElse(0D));
    }

    /**
     * 最近秩法计算 P95：index = ceil(p/100 * n) - 1。
     */
    private static long percentile(List<Integer> values, double percent) {
        if (values.isEmpty()) {
            return 0L;
        }
        List<Integer> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int index = (int) Math.ceil(percent / 100D * sorted.size()) - 1;
        index = Math.max(0, Math.min(index, sorted.size() - 1));
        return sorted.get(index);
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static double round3(double value) {
        return Math.round(value * 1000D) / 1000D;
    }

    private static double round6(double value) {
        return EvalMetricsCalculator.round6(value);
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

    private record Range(LocalDateTime start, LocalDateTime end) {
    }

    private record UsageRow(String date, String route, Integer firstTokenMs,
                            Integer latencyMs, String status) {
    }

    private record ToolRow(String toolName, String status, Integer durationMs) {
    }

    /**
     * 按日期+路由累加，百分位在取全量明细后于 Java 侧计算。
     */
    private static final class UsageAccumulator {

        private final String date;
        private final String route;
        private long requests;
        private long success;
        private final List<Integer> firstTokens = new ArrayList<>();
        private final List<Integer> durations = new ArrayList<>();

        private UsageAccumulator(String date, String route) {
            this.date = date == null ? "" : date;
            this.route = route == null ? "" : route;
        }

        private void add(UsageRow row) {
            requests++;
            if ("completed".equals(row.status())) {
                success++;
            }
            if (row.firstTokenMs() != null) {
                firstTokens.add(row.firstTokenMs());
            }
            if (row.latencyMs() != null) {
                durations.add(row.latencyMs());
            }
        }

        private UsageTrendVO.UsageItemVO toVo() {
            return new UsageTrendVO.UsageItemVO(date, route, requests,
                    requests == 0 ? 0D : round3((double) success / requests),
                    percentile(firstTokens, 50),
                    percentile(firstTokens, 95),
                    percentile(durations, 95));
        }
    }

    private static final class ToolAccumulator {

        private final String toolName;
        private long calls;
        private long success;
        private final List<Integer> durations = new ArrayList<>();

        private ToolAccumulator(String toolName) {
            this.toolName = toolName;
        }

        private void add(ToolRow row) {
            calls++;
            if ("success".equals(row.status())) {
                success++;
            }
            if (row.durationMs() != null) {
                durations.add(row.durationMs());
            }
        }

        private ToolUsageVO.ToolUsageItemVO toVo() {
            return new ToolUsageVO.ToolUsageItemVO(toolName, calls,
                    calls == 0 ? 0D : round3((double) success / calls),
                    percentile(durations, 95));
        }
    }
}
