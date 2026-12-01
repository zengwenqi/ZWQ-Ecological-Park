package com.agenthub.attachment.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 附件上传规则：类型、大小与数量，契约见 05 §12.2 与 §6 限制。
 */
public final class AttachmentPolicy {

    /** 单轮可携带的附件数上限，契约 05 §12.2 */
    public static final int MAX_PER_MESSAGE = 5;

    private AttachmentPolicy() {
    }

    /**
     * 校验扩展名是否在白名单内，返回小写扩展名。
     */
    public static String requireExtension(String fileName, List<String> allowedFileTypes) {
        String ext = extensionOf(fileName);
        Set<String> allowed = allowedFileTypes == null
                ? Set.of()
                : allowedFileTypes.stream().map(value -> value.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
        if (!allowed.contains(ext)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "仅支持 " + String.join("、", allowed) + " 格式的文件");
        }
        return ext;
    }

    public static String extensionOf(String fileName) {
        String name = fileName == null ? "" : fileName.trim();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static void requireSize(long sizeBytes, int maxUploadMb) {
        if (sizeBytes <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件内容为空");
        }
        long maxBytes = (long) maxUploadMb * 1024 * 1024;
        if (sizeBytes > maxBytes) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件大小不能超过 " + maxUploadMb + "MB");
        }
    }

    public static void requireCount(int count) {
        if (count > MAX_PER_MESSAGE) {
            throw new BusinessException(ErrorCode.ATTACHMENT_LIMIT);
        }
    }
}
