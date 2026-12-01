package com.agenthub.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 用户信任设备 {@code user_trusted_device}，DDL 见 V40 迁移。
 *
 * <p>登录设备信任风控的持久化锚点：设备（而非 IP）作为信任单位，
 * 出差换 IP 不触发挑战，仅当地点变化时发站内通知提醒。</p>
 */
@TableName("user_trusted_device")
public class UserTrustedDevice {

    @TableId(type = IdType.INPUT)
    private String id;

    private String userId;

    /** 浏览器端生成并持久化在 localStorage 的稳定设备标识 */
    private String deviceId;

    private String deviceName;

    private String lastIp;

    private String lastRegion;

    private LocalDateTime trustedAt;

    private LocalDateTime lastLoginAt;

    private LocalDateTime expiresAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public void setDeviceName(String deviceName) {
        this.deviceName = deviceName;
    }

    public String getLastIp() {
        return lastIp;
    }

    public void setLastIp(String lastIp) {
        this.lastIp = lastIp;
    }

    public String getLastRegion() {
        return lastRegion;
    }

    public void setLastRegion(String lastRegion) {
        this.lastRegion = lastRegion;
    }

    public LocalDateTime getTrustedAt() {
        return trustedAt;
    }

    public void setTrustedAt(LocalDateTime trustedAt) {
        this.trustedAt = trustedAt;
    }

    public LocalDateTime getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(LocalDateTime lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
