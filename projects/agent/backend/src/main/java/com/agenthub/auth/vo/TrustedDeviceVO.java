package com.agenthub.auth.vo;

/**
 * 信任设备展示视图，时间均为 epoch 毫秒（UTC）。
 *
 * @param expiresAt 信任到期时间：每次登录自动滚动续 30 天
 */
public record TrustedDeviceVO(String id, String deviceId, String deviceName, String lastIp,
                              String lastRegion, Long trustedAt, Long lastLoginAt, Long expiresAt) {
}
