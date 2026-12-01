package com.agenthub.chat.agent;

import java.util.List;

/**
 * 调用智能面的单轮请求。
 *
 * @param requestId          客户端请求标识，同时作为幂等键透传
 * @param userId             归属用户
 * @param conversationId     会话标识
 * @param userMessageId      已落库的用户消息标识
 * @param assistantMessageId 已占位的助手消息标识，智能面可回传用于关联
 * @param content            用户输入（已去首尾空白）
 * @param kbIds              知识库范围
 * @param mode               auto/fast/deep
 * @param route              Java 控制面判定的路径
 * @param model              Java 模型路由选定的模型名
 * @param traceId            链路标识，透传为 {@code X-Trace-Id}
 * @param attachmentDocIds   已就绪的临时文档标识，最多 5 个
 * @param allowedTools       当前用户已授权的工具逻辑名（点号形式，最多 50 个）
 * @param memorySnippets     本轮注入的长期记忆摘要，供上游拼装系统提示
 * @param summary            滚动摘要，覆盖最近轮次之前的旧消息
 * @param history            最近轮次的历史消息（升序，已按预算裁剪）
 * @param baseUrl            自定义模型的接口地址，空表示沿用 Python 全局配置
 * @param apiKey             自定义模型的明文密钥，空表示沿用 Python 全局配置
 * @param workspaceFolderId  会话绑定的工作空间目录，空表示本轮不启用文件工具
 */
public record AgentStreamRequest(
        String requestId,
        String userId,
        String conversationId,
        String userMessageId,
        String assistantMessageId,
        String content,
        List<String> kbIds,
        String mode,
        String route,
        String model,
        String traceId,
        List<String> attachmentDocIds,
        List<String> allowedTools,
        List<String> memorySnippets,
        String summary,
        List<AgentHistoryMessage> history,
        String baseUrl,
        String apiKey,
        String workspaceFolderId) {
}
