package com.agenthub.system;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.system.dto.UpdateAlertSettingRequest;
import com.agenthub.system.entity.SystemAlertSetting;
import com.agenthub.system.mapper.SystemAlertSettingMapper;
import com.agenthub.system.vo.SystemAlertSettingVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * 系统告警全局开关与静默时段，契约见 05 §12.25。
 *
 * <p>自 O-3 起，Webhook 地址改由 {@link SystemAlertChannelService} 的多通道管理；
 * 本服务只保留全局开关与静默时段，发送时统一交给通道服务按级别分发。</p>
 */
@Service
public class SystemAlertSettingService {

    private static final Logger log = LoggerFactory.getLogger(SystemAlertSettingService.class);

    private static final String ID = "default";
    private static final int URL_MAX = 500;
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final Pattern TIME_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private final SystemAlertSettingMapper mapper;
    private final SystemAlertChannelService channelService;

    public SystemAlertSettingService(SystemAlertSettingMapper mapper,
                                     SystemAlertChannelService channelService) {
        this.mapper = mapper;
        this.channelService = channelService;
    }

    public SystemAlertSettingVO get() {
        return toVo(load());
    }

    /** 更新配置：地址需 http/https，静默时段需成对填写且格式为 HH:mm。 */
    public SystemAlertSettingVO update(UpdateAlertSettingRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "配置内容不能为空");
        }
        boolean enabled = Boolean.TRUE.equals(request.enabled());
        String url = trimToNull(request.webhookUrl());
        if (url != null) {
            if (url.length() > URL_MAX) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "Webhook 地址不能超过 500 个字符");
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "Webhook 地址需以 http:// 或 https:// 开头");
            }
        }
        String start = normalizeTime(request.quietStart(), "静默开始时间");
        String end = normalizeTime(request.quietEnd(), "静默结束时间");
        if ((start == null) != (end == null)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "静默时段需同时填写开始与结束时间");
        }

        mapper.update(null, Wrappers.<SystemAlertSetting>lambdaUpdate()
                .set(SystemAlertSetting::getEnabled, enabled ? 1 : 0)
                .set(SystemAlertSetting::getWebhookUrl, url)
                .set(SystemAlertSetting::getQuietStart, start)
                .set(SystemAlertSetting::getQuietEnd, end)
                .set(SystemAlertSetting::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(SystemAlertSetting::getId, ID));
        return get();
    }

    /** 当前是否处于静默时段（东八区），未配置时恒为 false。 */
    public boolean isQuietNow() {
        return inQuiet(load());
    }

    /** 发送告警：未启用或静默中直接跳过，投递由通道服务按严重级别分发。 */
    public void notifyExternal(String reason, String level) {
        SystemAlertSetting setting = load();
        if (!Integer.valueOf(1).equals(setting.getEnabled())) {
            return;
        }
        if (inQuiet(setting)) {
            log.info("外部告警处于静默时段，跳过发送 reason={}", reason);
            return;
        }
        channelService.dispatch(reason, level);
    }

    /** 测试发送：向全部启用通道投递，返回是否全部被对端成功接收。 */
    public boolean test() {
        return channelService.testAll();
    }

    private boolean inQuiet(SystemAlertSetting setting) {
        if (setting == null
                || !StringUtils.hasText(setting.getQuietStart())
                || !StringUtils.hasText(setting.getQuietEnd())) {
            return false;
        }
        try {
            LocalTime now = LocalTime.now(EAST8);
            LocalTime start = LocalTime.parse(setting.getQuietStart());
            LocalTime end = LocalTime.parse(setting.getQuietEnd());
            if (start.equals(end)) {
                return false;
            }
            if (start.isBefore(end)) {
                return !now.isBefore(start) && now.isBefore(end);
            }
            return !now.isBefore(start) || now.isBefore(end);
        } catch (DateTimeParseException ex) {
            return false;
        }
    }

    private String normalizeTime(String value, String field) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        if (!TIME_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, field + "需为 HH:mm 格式");
        }
        return trimmed;
    }

    private SystemAlertSetting load() {
        SystemAlertSetting setting = mapper.selectById(ID);
        if (setting == null) {
            setting = new SystemAlertSetting();
            setting.setId(ID);
            setting.setEnabled(0);
        }
        return setting;
    }

    private SystemAlertSettingVO toVo(SystemAlertSetting setting) {
        return new SystemAlertSettingVO(
                Integer.valueOf(1).equals(setting.getEnabled()),
                setting.getWebhookUrl(),
                setting.getQuietStart(),
                setting.getQuietEnd(),
                inQuiet(setting),
                setting.getUpdatedAt() == null
                        ? null
                        : setting.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    private String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
