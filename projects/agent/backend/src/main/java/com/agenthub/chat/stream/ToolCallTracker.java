package com.agenthub.chat.stream;

import com.agenthub.common.error.ErrorCode;
import com.agenthub.tool.entity.ToolCallLog;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具调用超时判定，纯内存实现，便于单测。
 *
 * <p>上游的 {@code tool_result} 可能报告成功但实际耗时超过服务级超时，
 * 此时以 {@code timeout} 落库并回传错误码 {@link ErrorCode#TOOL_TIMEOUT}；
 * 流结束时仍未返回的调用统一按超时/取消收尾，避免时间线一直停在 running。</p>
 */
public final class ToolCallTracker {

    /**
     * @param argsDigest 入参摘要，落库用
     */
    private record Pending(String callId,
                           String tool,
                           String server,
                           String argsDigest,
                           long startedAt) {
    }

    /**
     * @param timedOut 是否判定为超时
     */
    public record Verdict(String callId,
                          String tool,
                          String server,
                          String argsDigest,
                          String status,
                          int durationMs,
                          String errorCode,
                          boolean timedOut) {
    }

    private final long timeoutMs;
    private final Map<String, Pending> pending = new LinkedHashMap<>();

    public ToolCallTracker(long timeoutMs) {
        this.timeoutMs = Math.max(1, timeoutMs);
    }

    public long timeoutMs() {
        return timeoutMs;
    }

    public void start(String callId, String tool, String server, String argsDigest, long startedAt) {
        if (!StringUtils.hasText(callId)) {
            return;
        }
        pending.put(callId, new Pending(callId, tool, server, argsDigest, startedAt));
    }

    /**
     * 收到 {@code tool_result}：耗时取上游上报值与本地观察值的较大者，超过阈值即判定超时。
     */
    public Verdict resolve(String callId, String tool, String status, int reportedDurationMs, long now) {
        Pending tracked = pending.remove(callId);
        String resolvedTool = tracked == null ? tool : tracked.tool();
        String server = tracked == null ? null : tracked.server();
        String argsDigest = tracked == null ? "" : tracked.argsDigest();
        long observed = tracked == null ? 0 : Math.max(0, now - tracked.startedAt());
        int duration = (int) Math.max(Math.max(0, reportedDurationMs), observed);
        String resolvedStatus = StringUtils.hasText(status) ? status : ToolCallLog.STATUS_SUCCESS;
        if (duration > timeoutMs) {
            return new Verdict(callId, resolvedTool, server, argsDigest,
                    ToolCallLog.STATUS_TIMEOUT, duration, String.valueOf(ErrorCode.TOOL_TIMEOUT.getCode()), true);
        }
        return new Verdict(callId, resolvedTool, server, argsDigest, resolvedStatus, duration, null, false);
    }

    /**
     * 流结束时收尾：仍未返回的调用按「已超时」或「已取消」给出终态。
     */
    public List<Verdict> drain(long now) {
        List<Verdict> verdicts = new ArrayList<>();
        Iterator<Map.Entry<String, Pending>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Pending item = iterator.next().getValue();
            iterator.remove();
            long elapsed = Math.max(0, now - item.startedAt());
            boolean timedOut = elapsed >= timeoutMs;
            verdicts.add(new Verdict(item.callId(), item.tool(), item.server(), item.argsDigest(),
                    timedOut ? ToolCallLog.STATUS_TIMEOUT : ToolCallLog.STATUS_CANCELLED,
                    (int) Math.min(Integer.MAX_VALUE, elapsed),
                    timedOut ? String.valueOf(ErrorCode.TOOL_TIMEOUT.getCode()) : null,
                    timedOut));
        }
        return verdicts;
    }
}
