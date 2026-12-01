package com.agenthub.auth.service;

import com.agenthub.auth.entity.UserTrustedDevice;
import com.agenthub.auth.mapper.UserTrustedDeviceMapper;
import com.agenthub.auth.vo.TrustedDeviceVO;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 信任设备管理：以「设备」为信任锚点（IP 仅记录展示，不参与判定），信任周期 30 天滚动。
 *
 * <p>每次成功登录刷新最近登录时间并把到期时间续满 30 天；撤销为硬删除，
 * 同一设备再次登录会重新走邮箱验证码挑战流程。</p>
 */
@Service
public class TrustedDeviceService {

    private static final Logger log = LoggerFactory.getLogger(TrustedDeviceService.class);

    /** 信任周期：到期时间随每次登录滚动续满 */
    private static final Duration TRUST_TTL = Duration.ofDays(30);

    /** 单用户设备数上限：超出时淘汰最久未登录的记录 */
    private static final int DEVICE_LIMIT = 20;

    /**
     * 信任登记结果。
     *
     * @param newlyTrusted  是否新信任（首次登记或过期后重新信任，用于走「新设备」通知文案）
     * @param previousRegion 更新前的归属地，调用方据此判断信任设备是否换了地点
     */
    public record TrustOutcome(boolean newlyTrusted, String previousRegion) {
    }

    private final UserTrustedDeviceMapper mapper;

    public TrustedDeviceService(UserTrustedDeviceMapper mapper) {
        this.mapper = mapper;
    }

    /** 查询有效信任记录：登记存在且未过期，否则返回 {@code null} */
    public UserTrustedDevice findTrusted(String userId, String deviceId) {
        if (!StringUtils.hasText(deviceId)) {
            return null;
        }
        UserTrustedDevice device = mapper.selectOne(Wrappers.<UserTrustedDevice>lambdaQuery()
                .eq(UserTrustedDevice::getUserId, userId)
                .eq(UserTrustedDevice::getDeviceId, deviceId));
        if (device == null || device.getExpiresAt() == null) {
            return null;
        }
        return device.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC)) ? device : null;
    }

    /**
     * 登记或刷新信任：首次登录插入新纪录，后续登录刷新设备名、IP、归属地、
     * 最近登录时间，并把 30 天滚动到期时间续满。
     */
    public TrustOutcome trustOrTouch(String userId, String deviceId, String deviceName, String ip, String region) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        UserTrustedDevice existing = mapper.selectOne(Wrappers.<UserTrustedDevice>lambdaQuery()
                .eq(UserTrustedDevice::getUserId, userId)
                .eq(UserTrustedDevice::getDeviceId, deviceId));
        if (existing == null) {
            UserTrustedDevice device = new UserTrustedDevice();
            device.setId(Ulid.generate());
            device.setUserId(userId);
            device.setDeviceId(deviceId);
            device.setDeviceName(safeText(deviceName));
            device.setLastIp(safeText(ip));
            device.setLastRegion(safeText(region));
            device.setTrustedAt(now);
            device.setLastLoginAt(now);
            device.setExpiresAt(now.plus(TRUST_TTL));
            device.setCreatedAt(now);
            device.setUpdatedAt(now);
            mapper.insert(device);
            evictBeyondLimit(userId);
            log.info("新设备已信任 userId={} deviceName={} region={}", userId, deviceName, region);
            return new TrustOutcome(true, null);
        }

        String previousRegion = existing.getLastRegion();
        boolean wasExpired = existing.getExpiresAt() == null || !existing.getExpiresAt().isAfter(now);
        existing.setDeviceName(safeText(deviceName));
        existing.setLastIp(safeText(ip));
        existing.setLastRegion(safeText(region));
        existing.setLastLoginAt(now);
        existing.setExpiresAt(now.plus(TRUST_TTL));
        existing.setUpdatedAt(now);
        mapper.updateById(existing);
        return new TrustOutcome(wasExpired, previousRegion);
    }

    /** 本人信任设备列表，按最近登录倒序 */
    public List<TrustedDeviceVO> listByUser(String userId) {
        return mapper.selectList(Wrappers.<UserTrustedDevice>lambdaQuery()
                        .eq(UserTrustedDevice::getUserId, userId)
                        .orderByDesc(UserTrustedDevice::getLastLoginAt))
                .stream()
                .map(this::toVo)
                .toList();
    }

    /** 撤销单台设备信任（硬删除），撤销后该设备再登录会重新触发挑战 */
    public void revoke(String userId, String id) {
        int deleted = mapper.delete(Wrappers.<UserTrustedDevice>lambdaQuery()
                .eq(UserTrustedDevice::getId, id)
                .eq(UserTrustedDevice::getUserId, userId));
        if (deleted == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "设备不存在或已撤销");
        }
    }

    /** 撤销全部信任设备，返回实际删除条数 */
    public int revokeAll(String userId) {
        return mapper.delete(Wrappers.<UserTrustedDevice>lambdaQuery()
                .eq(UserTrustedDevice::getUserId, userId));
    }

    /** 设备数上限保护：超出时淘汰最久未登录的记录 */
    private void evictBeyondLimit(String userId) {
        List<UserTrustedDevice> devices = mapper.selectList(Wrappers.<UserTrustedDevice>lambdaQuery()
                .eq(UserTrustedDevice::getUserId, userId)
                .orderByDesc(UserTrustedDevice::getLastLoginAt));
        if (devices.size() <= DEVICE_LIMIT) {
            return;
        }
        devices.subList(DEVICE_LIMIT, devices.size())
                .forEach(device -> mapper.deleteById(device.getId()));
    }

    private TrustedDeviceVO toVo(UserTrustedDevice device) {
        return new TrustedDeviceVO(
                device.getId(),
                device.getDeviceId(),
                device.getDeviceName(),
                device.getLastIp(),
                device.getLastRegion(),
                toEpochMillis(device.getTrustedAt()),
                toEpochMillis(device.getLastLoginAt()),
                toEpochMillis(device.getExpiresAt()));
    }

    private Long toEpochMillis(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private String safeText(String value) {
        return StringUtils.hasText(value) ? value.trim() : "";
    }
}
