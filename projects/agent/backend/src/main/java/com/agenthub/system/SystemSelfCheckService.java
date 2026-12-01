package com.agenthub.system;

import com.agenthub.agent.health.PythonHealthMonitor;
import com.agenthub.config.AppProperties;
import com.agenthub.system.vo.SystemSelfCheckVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.time.Duration;

/**
 * 管理端系统自检：数据库连通性、Redis 连通性与 JVM 运行指标。
 *
 * <p>探活失败不抛异常，统一在结果中标记 {@code ok=false}，让管理员看到完整快照。</p>
 */
@Service
public class SystemSelfCheckService {

    private static final Logger log = LoggerFactory.getLogger(SystemSelfCheckService.class);

    private static final String DB_PROBE_SQL = "SELECT 1";
    private static final long MB = 1024L * 1024L;

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final PythonHealthMonitor healthMonitor;
    private final AppProperties properties;
    private final long startedAt = System.currentTimeMillis();

    public SystemSelfCheckService(JdbcTemplate jdbcTemplate,
                                  StringRedisTemplate redisTemplate,
                                  PythonHealthMonitor healthMonitor,
                                  AppProperties properties) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.healthMonitor = healthMonitor;
        this.properties = properties;
    }

    public SystemSelfCheckVO check() {
        SystemSelfCheckVO.ComponentCheck database = checkDatabase();
        SystemSelfCheckVO.ComponentCheck redis = checkRedis();
        SystemSelfCheckVO.ComponentCheck python = checkPython();
        String status = database.ok() && redis.ok() && python.ok() ? "up" : "degraded";
        return new SystemSelfCheckVO(status, properties.app().version(), System.currentTimeMillis(),
                Duration.ofMillis(System.currentTimeMillis() - startedAt).toSeconds(),
                database, redis, python, jvmMetrics());
    }

    /**
     * 智能面健康取最近一次 I-22 探测结果；首次自检时同步补一次探测。
     */
    private SystemSelfCheckVO.ComponentCheck checkPython() {
        if (!healthMonitor.active()) {
            return new SystemSelfCheckVO.ComponentCheck("python", true, 0, "未启用（Mock 模式）");
        }
        PythonHealthMonitor.Snapshot snapshot = healthMonitor.snapshot();
        if (snapshot == null) {
            healthMonitor.probe();
            snapshot = healthMonitor.snapshot();
        }
        if (snapshot == null) {
            return new SystemSelfCheckVO.ComponentCheck("python", false, 0, "尚未探测");
        }
        boolean ok = !"down".equals(snapshot.status());
        String message;
        if ("up".equals(snapshot.status())) {
            message = "连接正常";
        } else if ("degraded".equals(snapshot.status())) {
            String detail = snapshot.degradedSummary();
            message = detail.isEmpty() ? "降级运行" : "降级：" + detail;
        } else {
            message = snapshot.message() == null || snapshot.message().isEmpty()
                    ? "连接失败" : snapshot.message();
        }
        if (healthMonitor.breakerOpen()) {
            message = message + "（熔断中，深度能力已降级）";
        }
        return new SystemSelfCheckVO.ComponentCheck("python", ok, snapshot.latencyMs(), message);
    }

    private SystemSelfCheckVO.ComponentCheck checkDatabase() {
        long start = System.nanoTime();
        try {
            jdbcTemplate.queryForObject(DB_PROBE_SQL, Integer.class);
            return new SystemSelfCheckVO.ComponentCheck("database", true, elapsedMs(start), "连接正常");
        } catch (RuntimeException ex) {
            log.warn("系统自检：数据库探活失败 error={}", ex.getMessage());
            return new SystemSelfCheckVO.ComponentCheck("database", false, elapsedMs(start), "连接失败");
        }
    }

    private SystemSelfCheckVO.ComponentCheck checkRedis() {
        long start = System.nanoTime();
        RedisConnection connection = null;
        try {
            RedisConnectionFactory factory = redisTemplate.getConnectionFactory();
            if (factory == null) {
                return new SystemSelfCheckVO.ComponentCheck("redis", false, elapsedMs(start), "未配置 Redis");
            }
            connection = factory.getConnection();
            String pong = connection.ping();
            boolean ok = "PONG".equalsIgnoreCase(pong);
            return new SystemSelfCheckVO.ComponentCheck("redis", ok, elapsedMs(start), ok ? "连接正常" : "响应异常");
        } catch (RuntimeException ex) {
            log.warn("系统自检：Redis 探活失败 error={}", ex.getMessage());
            return new SystemSelfCheckVO.ComponentCheck("redis", false, elapsedMs(start), "连接失败");
        } finally {
            if (connection != null) {
                connection.close();
            }
        }
    }

    private SystemSelfCheckVO.JvmMetrics jvmMetrics() {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        return new SystemSelfCheckVO.JvmMetrics(heap.getUsed() / MB, heap.getMax() / MB,
                Runtime.getRuntime().availableProcessors(),
                ManagementFactory.getThreadMXBean().getThreadCount(),
                System.getProperty("java.version"));
    }

    private long elapsedMs(long startNanos) {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000);
    }
}
