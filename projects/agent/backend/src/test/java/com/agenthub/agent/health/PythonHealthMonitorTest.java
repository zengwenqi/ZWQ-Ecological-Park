package com.agenthub.agent.health;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PythonHealthMonitorTest {

    private static final AppProperties.Agent.Health HEALTH = new AppProperties.Agent.Health(
            true, Duration.ofSeconds(30), Duration.ofSeconds(2), 3, Duration.ofMillis(60));

    private final PythonHealthClient client = mock(PythonHealthClient.class);

    @Test
    void opens_breaker_after_three_consecutive_down_probes() {
        when(client.report()).thenThrow(new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "连接拒绝"));
        PythonHealthMonitor monitor = new PythonHealthMonitor(HEALTH, client, true);

        monitor.probe();
        monitor.probe();
        assertThat(monitor.isDeepAvailable()).isTrue();

        monitor.probe();
        assertThat(monitor.breakerOpen()).isTrue();
        assertThat(monitor.isDeepAvailable()).isFalse();
        assertThat(monitor.snapshot().status()).isEqualTo("down");
    }

    @Test
    void healthy_probe_closes_breaker_and_resets_counter() {
        when(client.report()).thenThrow(new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "连接拒绝"));
        PythonHealthMonitor monitor = new PythonHealthMonitor(HEALTH, client, true);
        openBreaker(monitor);
        assertThat(monitor.isDeepAvailable()).isFalse();

        doReturn(report("up")).when(client).report();
        monitor.probe();

        assertThat(monitor.breakerOpen()).isFalse();
        assertThat(monitor.isDeepAvailable()).isTrue();
        assertThat(monitor.snapshot().status()).isEqualTo("up");

        // 计数已归零，单次失败不会立刻重新熔断
        when(client.report()).thenThrow(new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "连接拒绝"));
        monitor.probe();
        assertThat(monitor.breakerOpen()).isFalse();
    }

    @Test
    void half_open_after_open_window_expires() throws InterruptedException {
        when(client.report()).thenThrow(new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "连接拒绝"));
        PythonHealthMonitor monitor = new PythonHealthMonitor(HEALTH, client, true);
        openBreaker(monitor);
        assertThat(monitor.isDeepAvailable()).isFalse();

        Thread.sleep(90);

        assertThat(monitor.breakerOpen()).isFalse();
        assertThat(monitor.isDeepAvailable()).isTrue();
    }

    @Test
    void degraded_report_summarizes_unhealthy_components() {
        when(client.report()).thenReturn(report("degraded"));
        PythonHealthMonitor monitor = new PythonHealthMonitor(HEALTH, client, true);

        monitor.probe();

        assertThat(monitor.isDeepAvailable()).isTrue();
        assertThat(monitor.snapshot().degradedSummary()).isEqualTo("embedding:down");
    }

    @Test
    void inactive_monitor_keeps_deep_available() {
        when(client.report()).thenThrow(new BusinessException(ErrorCode.AGENT_UNAVAILABLE, "连接拒绝"));
        PythonHealthMonitor monitor = new PythonHealthMonitor(HEALTH, client, false);

        monitor.probe();

        assertThat(monitor.active()).isFalse();
        assertThat(monitor.isDeepAvailable()).isTrue();
        assertThat(monitor.snapshot()).isNull();
    }

    private static void openBreaker(PythonHealthMonitor monitor) {
        monitor.probe();
        monitor.probe();
        monitor.probe();
    }

    private static PythonHealthClient.HealthReport report(String status) {
        return new PythonHealthClient.HealthReport(status, "1.0.0", System.currentTimeMillis(), List.of(
                new PythonHealthClient.Component("mysql", "up", 3, ""),
                new PythonHealthClient.Component("embedding", status.equals("degraded") ? "down" : "up",
                        12, "")));
    }
}
