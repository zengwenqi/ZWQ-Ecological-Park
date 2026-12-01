package com.agenthub.attachment.vo;

/**
 * 附件上传结果，字段见 05 §12.2。
 *
 * @param docId     文档标识，发送消息时作为 {@code attachments} 传入
 * @param kbId      所属临时知识库
 * @param name      原始文件名
 * @param status    pending/ready；ready 才可用于对话
 * @param expiresAt 过期时间（毫秒），上传后 24 小时
 */
public record AttachmentVO(
        String docId,
        String kbId,
        String name,
        String status,
        long expiresAt) {
}
