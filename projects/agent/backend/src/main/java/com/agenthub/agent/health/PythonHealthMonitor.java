package com.agenthub.agent.health;

import com.agenthub.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 智能面健康探测与熔断，契约见 05 §13.10、降级矩阵见 04 §12.1。
 *
 * <p>每 30 秒调用 I-22：连续 {@code breakerFailures} 次 down 打开熔断，
 * 熔断期间深度能力降级为快路径；打开时长到期后放行一次请求做半开探测，
 * 下一次健康探测成功即关闭熔断。Mock 模式下探测整体关闭。</p>
 */
@Component
public class PythonHealthMonitor {

    private static final Logger log = LoggerFactory.getLogger(PythonHealthMonitor.class);

    private final AppProperties.Agent.Health health;
    private final PythonHealthClient client;
    private final boolean active;

    private final AtomicInteger consecutiveDown = new AtomicInteger();
    private volatile Snapshot snapshot;
    private volatile long openUntil;

    @Autowired
    public PythonHealthMonitor(AppProperties properties, PythonHealthClient client) {
        this(healthOf(properties), client, !properties.agent().mockEnabled());
    }

    PythonHealthMonitor(AppProperties.Agent.Health health, PythonHealthClient client, boolean active) {
        this.health = health == null ? AppProperties.Agent.Health.DEFAULT : health;
        this.client = client;
        this.active = active && this.health.enabled();
    }

    private static AppProperties.Agent.Health healthOf(AppProperties properties) {
        AppProperties.Agent.Health value = properties.agent().health();
        return value == null ? AppProperties.Agent.Health.DEFAULT : value;
    }

    @Scheduled(initialDelayString = "5000", fixedDelayString = "${agenthub.agent.health.interval:30s}")
    public void scheduledProbe() {
        if (!active) {
            return;
        }
        probe();
    }

    /**
     * 立即探测一次；失败只记录状态与日志，不向外抛异常。
     */
    public synchronized void probe() {
        if (!active) {
            return;
        }
        long start = System.nanoTime();
        try {
            PythonHealthClient.HealthReport report = client.report();
            long latency = elapsedMs(start);
            boolean down = "down".equals(report.status());
            snapshot = new Snapshot(report.status(), report.version(), report.checkedAt(), latency,
                    down ? "健康检查返回 down" : "", report.components());
            if (down) {
                onDown(latency, "智能面健康检查返回 down");
            } else {
                onUp(report.status(), latency);
            }
        } catch (RuntimeException ex) {
            long latency = elapsedMs(start);
            List<PythonHealthClient.Component> components = snapshot == null ? List.of() : snapshot.components();
            snapshot = new Snapshot("down", snapshot == null ? "" : snapshot.version(), 0, latency,
                    ex.getMessage() == null ? "探测失败" : ex.getMessage(), components);
            onDown(latency, ex.getMessage());
        }
    }

    private void onUp(String status, long latency) {
        int previous = consecutiveDown.getAndSet(0);
        boolean wasOpen = breakerOpen();
        openUntil = 0;
        if (wasOpen) {
            log.info("智能面熔断已关闭 status={} latency={}ms", status, latency);
        } else if (previous > 0) {
            log.info("智能面健康恢复 status={} latency={}ms", status, latency);
        }
    }

    private void onDown(long latency, String message) {
        int failures = consecutiveDown.incrementAndGet();
        int threshold = Math.max(1, health.breakerFailures());
        log.warn("智能面健康探测失败 consecutive={}/{} latency={}ms error={}",
                failures, threshold, latency, message);
        if (failures >= threshold) {
            boolean wasOpen = breakerOpen();
            Duration open = health.breakerOpen() == null ? Duration.ofSeconds(30) : health.breakerOpen();
            openUntil = System.currentTimeMillis() + open.toMillis();
            if (!wasOpen) {
                log.warn("智能面熔断打开，深度能力降级快路径 open={}ms", open.toMillis());
            }
        }
    }

    /**
     * 深度能力是否可用；熔断打开期间返回 false，调用方应强制快路径并禁用检索与工具。
     */
    public boolean isDeepAvailable() {
        if (!active || openUntil == 0) {
            return true;
        }
        return System.currentTimeMillis() >= openUntil;
    }

    public boolean breakerOpen() {
        return openUntil > 0 && System.currentTimeMillis() < openUntil;
    }

    public boolean active() {
        return active;
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    /**
     * 最近一次探测结果；{@code status} 取 I-22 的 up/degraded/down。
     */
    public record Snapshot(String status, String version, long checkedAt, long latencyMs,
                           String message, List<PythonHealthClient.Component> components) {

        /** 非 up 组件的摘要，便于系统自检直接展示。 */
        public String degradedSummary() {
            return components.stream()
                    .filter(item -> !"up".equals(item.status()))
                    .map(item -> item.name() + ":" + item.status())
                    .collect(Collectors.joining(", "));
        }
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0, (System.nanoTime() - startNanos) / 1_000_000);
    }
}
