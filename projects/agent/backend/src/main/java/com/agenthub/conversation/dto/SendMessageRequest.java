package com.agenthub.conversation.dto;

import java.util.List;

/**
 * 发送消息请求，契约 §12.2。内容与模式的校验在服务层，以便返回 20005 等业务码。
 */
public record SendMessageRequest(
        String content,
        List<String> kbIds,
        String mode,
        List<String> attachments,
        String regenerateFromMessageId,
        String modelId) {
}
