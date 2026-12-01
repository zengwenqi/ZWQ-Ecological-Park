package com.agenthub.dashboard.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DashboardServiceTest {

    @Test
    void failureReasonPrefersErrorCode() {
        assertThat(DashboardService.failureReason("40001", "timeout")).isEqualTo("工具调用超时");
        assertThat(DashboardService.failureReason("40002", "failed")).isEqualTo("工具未授权");
        assertThat(DashboardService.failureReason("99999", "failed")).isEqualTo("错误码 99999");
    }

    @Test
    void failureReasonFallsBackToStatus() {
        assertThat(DashboardService.failureReason(null, "failed")).isEqualTo("工具执行失败");
        assertThat(DashboardService.failureReason("", "timeout")).isEqualTo("工具调用超时");
        assertThat(DashboardService.failureReason(null, "cancelled")).isEqualTo("调用已取消");
        assertThat(DashboardService.failureReason(null, "unknown")).isEqualTo("其他失败");
    }
}
