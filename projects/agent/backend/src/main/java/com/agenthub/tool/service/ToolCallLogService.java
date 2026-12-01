package com.agenthub.tool.service;

import com.agenthub.common.util.Ulid;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 对话流中的工具调用日志写入，供审计与看板统计使用（05 §4.4）。
 */
@Service
public class ToolCallLogService {

    private static final Logger log = LoggerFactory.getLogger(ToolCallLogService.class);
    private static final int DIGEST_MAX = 1024;
    private static final String UNKNOWN_SERVER = "unknown";

    public record Record(String traceId,
                         String userId,
                         String conversationId,
                         String messageId,
                         String serverSlug,
                         String toolName,
                         String callId,
                         String argsDigest,
                         String resultDigest,
                         String status,
                         int durationMs,
                         String errorCode) {
    }

    private final ToolCallLogMapper callLogMapper;
    private final McpServerMapper serverMapper;

    public ToolCallLogService(ToolCallLogMapper callLogMapper, McpServerMapper serverMapper) {
        this.callLogMapper = callLogMapper;
        this.serverMapper = serverMapper;
    }

    public void record(Record record) {
        try {
            ToolCallLog row = new ToolCallLog();
            row.setId(Ulid.generate());
            String traceId = StringUtils.hasText(record.traceId()) ? record.traceId() : Ulid.generate();
            row.setTraceId(traceId.length() > 32 ? traceId.substring(0, 32) : traceId);
            row.setUserId(record.userId());
            row.setConversationId(record.conversationId());
            row.setMessageId(record.messageId());
            row.setServerId(resolveServerId(record.serverSlug()));
            row.setToolName(truncate(record.toolName(), 96));
            row.setCallId(truncate(record.callId(), 64));
            row.setArgsDigest(truncate(record.argsDigest(), DIGEST_MAX));
            row.setResultDigest(truncate(record.resultDigest(), DIGEST_MAX));
            row.setStatus(record.status());
            row.setDurationMs(Math.max(0, record.durationMs()));
            row.setErrorCode(record.errorCode());
            row.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            callLogMapper.insert(row);
        } catch (RuntimeException ex) {
            log.warn("工具调用日志写入失败 tool={} callId={}", record.toolName(), record.callId(), ex);
        }
    }

    /**
     * 上游回传的可能是服务 slug（Mock 流）或服务 ID（Python 智能面），两种都换成服务 ID；
     * 查不到时写入占位值，避免日志丢失。
     */
    private String resolveServerId(String slugOrId) {
        if (StringUtils.hasText(slugOrId)) {
            McpServer server = serverMapper.selectOne(Wrappers.<McpServer>lambdaQuery()
                    .and(query -> query.eq(McpServer::getSlug, slugOrId)
                            .or().eq(McpServer::getId, slugOrId))
                    .last("LIMIT 1"));
            if (server != null) {
                return server.getId();
            }
        }
        return UNKNOWN_SERVER;
    }

    private String truncate(String value, int max) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
