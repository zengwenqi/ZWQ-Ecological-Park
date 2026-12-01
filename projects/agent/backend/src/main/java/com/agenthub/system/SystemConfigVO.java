package com.agenthub.system;

import java.util.List;

/**
 * 公开配置，见 05 契约 §12.10；前端启动时读取，避免把产品参数写死在客户端。
 */
public record SystemConfigVO(
        String appName,
        String version,
        boolean selfRegistrationEnabled,
        String defaultMode,
        int dailyTokenQuota,
        int maxUploadMb,
        List<String> allowedFileTypes,
        boolean memoryDefaultEnabled,
        String portalUrl,
        String ssoUrl) {
}
