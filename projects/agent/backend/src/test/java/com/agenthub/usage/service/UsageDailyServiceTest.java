package com.agenthub.usage.service;

import com.agenthub.usage.entity.UsageDaily;
import com.agenthub.usage.mapper.UsageDailyMapper;
import com.agenthub.usage.mapper.UsageRows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UsageDailyServiceTest {

    @Mock
    private UsageDailyMapper mapper;
    @Mock
    private StringRedisTemplate redisTemplate;

    private UsageDailyService service;

    @BeforeEach
    void setUp() {
        service = new UsageDailyService(mapper, redisTemplate);
    }

    @Test
    void refreshDayRewritesRowsWithCost() {
        UsageRows.Aggregate row = new UsageRows.Aggregate();
        row.setUserId("u1");
        row.setRoute("fast");
        row.setModel("deepseek-chat");
        row.setRequestCount(2);
        row.setSuccessCount(2);
        row.setInputTokens(10L);
        row.setOutputTokens(4L);
        when(mapper.aggregate(any(), any())).thenReturn(List.of(row));

        LocalDate date = LocalDate.of(2026, 1, 5);
        int saved = service.refreshDay(date);

        assertThat(saved).isEqualTo(1);
        verify(mapper).deleteByDate(date);
        ArgumentCaptor<UsageDaily> captor = ArgumentCaptor.forClass(UsageDaily.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getCostAmount()).isEqualByComparingTo(new BigDecimal("0.000052"));
    }

    @Test
    void todayTokensFallsBackToDetailWhenSummaryMissing() {
        LocalDate today = LocalDate.now(ZoneOffset.ofHours(8));
        when(mapper.countByDate(today)).thenReturn(0);
        when(mapper.detailTokens(any(), any(), eq("u1"))).thenReturn(120L);

        assertThat(service.todayTokens("u1")).isEqualTo(120L);
    }

    @Test
    void summaryEnsuresMissingDaysAndAggregatesTotals() {
        LocalDate from = LocalDate.of(2026, 1, 5);
        LocalDate to = LocalDate.of(2026, 1, 6);
        when(mapper.countByDate(any())).thenReturn(0);
        UsageRows.Total total = new UsageRows.Total();
        total.setRequestCount(3L);
        total.setSuccessCount(2L);
        total.setInputTokens(100L);
        total.setOutputTokens(50L);
        total.setCostAmount(new BigDecimal("0.0006"));
        when(mapper.total(eq(from), eq(to), eq("u1"))).thenReturn(total);
        when(mapper.distinctUsers(eq(from), eq(to), eq("u1"))).thenReturn(1);

        UsageDailyService.UsageSummary summary = service.summary(from, to, "u1");

        assertThat(summary.requests()).isEqualTo(3);
        assertThat(summary.success()).isEqualTo(2);
        assertThat(summary.totalTokens()).isEqualTo(150);
        assertThat(summary.activeUsers()).isEqualTo(1);
    }
}
