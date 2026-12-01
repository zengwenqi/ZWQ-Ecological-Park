package com.agenthub.chat.stream;

import com.agenthub.tool.entity.ToolCallLog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工具超时判定测试，覆盖 05 §11.7 的 status/errorCode 口径。
 */
class ToolCallTrackerTest {

    private static final long TIMEOUT = 10_000L;

    @Test
    void marksTimeoutWhenObservedDurationExceedsThreshold() {
        ToolCallTracker tracker = new ToolCallTracker(TIMEOUT);
        tracker.start("call_1", "mock.lookup", "mock", "{\"q\":\"x\"}", 0L);

        ToolCallTracker.Verdict verdict = tracker.resolve("call_1", "mock.lookup", "success", 120, 11_000L);

        assertThat(verdict.timedOut()).isTrue();
        assertThat(verdict.status()).isEqualTo(ToolCallLog.STATUS_TIMEOUT);
        assertThat(verdict.errorCode()).isEqualTo("40001");
        assertThat(verdict.durationMs()).isEqualTo(11_000);
        assertThat(verdict.argsDigest()).isEqualTo("{\"q\":\"x\"}");
    }

    @Test
    void keepsClientStatusWithinThreshold() {
        ToolCallTracker tracker = new ToolCallTracker(TIMEOUT);
        tracker.start("call_2", "mock.lookup", "mock", "", 1_000L);

        ToolCallTracker.Verdict verdict = tracker.resolve("call_2", "mock.lookup", "failed", 400, 1_500L);

        assertThat(verdict.timedOut()).isFalse();
        assertThat(verdict.status()).isEqualTo(ToolCallLog.STATUS_FAILED);
        assertThat(verdict.errorCode()).isNull();
        assertThat(verdict.durationMs()).isEqualTo(500);
    }

    @Test
    void drainClosesUnresolvedCallsAsTimeoutOrCancelled() {
        ToolCallTracker tracker = new ToolCallTracker(TIMEOUT);
        tracker.start("slow", "mock.slow", "mock", "", 0L);
        tracker.start("fresh", "mock.fresh", "mock", "", 9_500L);

        List<ToolCallTracker.Verdict> verdicts = tracker.drain(10_000L);

        assertThat(verdicts).hasSize(2);
        assertThat(verdicts.get(0).status()).isEqualTo(ToolCallLog.STATUS_TIMEOUT);
        assertThat(verdicts.get(0).timedOut()).isTrue();
        assertThat(verdicts.get(1).status()).isEqualTo(ToolCallLog.STATUS_CANCELLED);
        assertThat(verdicts.get(1).timedOut()).isFalse();
    }
}
