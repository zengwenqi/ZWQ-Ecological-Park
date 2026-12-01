package com.agenthub.system;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.system.dto.SaveAlertChannelRequest;
import com.agenthub.system.entity.SystemAlertChannel;
import com.agenthub.system.mapper.SystemAlertChannelMapper;
import com.agenthub.system.vo.SystemAlertChannelVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 系统告警通道多路复用与级别分流，契约见 05 §12.27。
 *
 * <p>全局开关与静默时段仍由 {@link SystemAlertSettingService} 控制；
 * 本服务只负责通道的增删改查与按严重级别的分发。</p>
 */
@Service
public class SystemAlertChannelService {

    private static final Logger log = LoggerFactory.getLogger(SystemAlertChannelService.class);

    static final String LEVEL_INFO = "info";
    static final String LEVEL_WARNING = "warning";
    static final String LEVEL_ERROR = "error";

    private static final Map<String, Integer> LEVEL_RANK = Map.of(
            LEVEL_INFO, 1,
            LEVEL_WARNING, 2,
            LEVEL_ERROR, 3);

    private static final int MAX_CHANNELS = 10;
    private static final int NAME_MAX = 64;
    private static final int URL_MAX = 500;
    private static final int KEYWORD_MAX = 200;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final ZoneOffset EAST8 = ZoneOffset.ofHours(8);
    private static final Pattern TIME_PATTERN = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private final SystemAlertChannelMapper mapper;

    public SystemAlertChannelService(SystemAlertChannelMapper mapper) {
        this.mapper = mapper;
    }

    /** 全量通道，按创建时间倒序。 */
    public List<SystemAlertChannelVO> list() {
        return mapper.selectList(Wrappers.<SystemAlertChannel>lambdaQuery()
                        .orderByDesc(SystemAlertChannel::getCreatedAt)
                        .orderByDesc(SystemAlertChannel::getId))
                .stream()
                .map(this::toVo)
                .toList();
    }

    public SystemAlertChannelVO create(SaveAlertChannelRequest request) {
        String name = requireName(request);
        String url = requireUrl(request);
        String level = normalizeLevel(request == null ? null : request.minLevel());
        String keyword = normalizeKeyword(request);
        String[] quiet = normalizeQuiet(request);
        long count = mapper.selectCount(Wrappers.<SystemAlertChannel>lambdaQuery());
        if (count >= MAX_CHANNELS) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "告警通道数量最多 10 个");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        SystemAlertChannel channel = new SystemAlertChannel();
        channel.setId(Ulid.generate());
        channel.setName(name);
        channel.setWebhookUrl(url);
        channel.setMinLevel(level);
        channel.setKeyword(keyword);
        channel.setQuietStart(quiet[0]);
        channel.setQuietEnd(quiet[1]);
        channel.setEnabled(enabledOrDefault(request));
        channel.setCreatedAt(now);
        channel.setUpdatedAt(now);
        mapper.insert(channel);
        return toVo(channel);
    }

    public SystemAlertChannelVO update(String id, SaveAlertChannelRequest request) {
        SystemAlertChannel channel = requireChannel(id);
        String name = requireName(request);
        String url = requireUrl(request);
        String level = normalizeLevel(request == null ? null : request.minLevel());
        String keyword = normalizeKeyword(request);
        String[] quiet = normalizeQuiet(request);
        int enabled = enabledOrDefault(request);

        mapper.update(null, Wrappers.<SystemAlertChannel>lambdaUpdate()
                .set(SystemAlertChannel::getName, name)
                .set(SystemAlertChannel::getWebhookUrl, url)
                .set(SystemAlertChannel::getMinLevel, level)
                .set(SystemAlertChannel::getKeyword, keyword)
                .set(SystemAlertChannel::getQuietStart, quiet[0])
                .set(SystemAlertChannel::getQuietEnd, quiet[1])
                .set(SystemAlertChannel::getEnabled, enabled)
                .set(SystemAlertChannel::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(SystemAlertChannel::getId, channel.getId()));
        return toVo(requireChannel(channel.getId()));
    }

    public void delete(String id) {
        requireChannel(id);
        mapper.deleteById(id);
    }

    /** 测试单个通道：忽略级别过滤与全局开关，返回对端是否返回 2xx。 */
    public boolean test(String id) {
        SystemAlertChannel channel = requireChannel(id);
        return send(channel, "AgentHub 告警测试", "这是一条测试消息，收到即表示通道可用。");
    }

    /** 测试全部启用通道，返回是否全部成功；没有任何启用通道时拒绝。 */
    public boolean testAll() {
        List<SystemAlertChannel> channels = enabledChannels();
        if (channels.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先配置并启用告警通道");
        }
        boolean allOk = true;
        for (SystemAlertChannel channel : channels) {
            allOk = send(channel, "AgentHub 告警测试", "这是一条测试消息，收到即表示通道可用。") && allOk;
        }
        return allOk;
    }

    /**
     * 按级别分发：仅投递给启用的通道，且通道最低级别不高于本次告警级别。
     * 配置了关键字的通道还需原因命中任一关键字；处于通道级静默时段则跳过。
     * 未知级别按 error 处理，确保不会漏发。
     */
    public void dispatch(String reason, String level) {
        String normalized = LEVEL_RANK.containsKey(level) ? level : LEVEL_ERROR;
        int rank = LEVEL_RANK.get(normalized);
        String content = reason == null ? "" : reason;
        for (SystemAlertChannel channel : enabledChannels()) {
            int minRank = LEVEL_RANK.getOrDefault(channel.getMinLevel(), LEVEL_RANK.get(LEVEL_WARNING));
            if (rank < minRank) {
                continue;
            }
            if (!matchesKeyword(channel.getKeyword(), content)) {
                continue;
            }
            if (inQuiet(channel.getQuietStart(), channel.getQuietEnd())) {
                log.info("告警通道处于静默时段，跳过发送 id={} reason={}", channel.getId(), content);
                continue;
            }
            send(channel, "系统自检告警", content);
        }
    }

    /** 关键字为空表示不过滤；否则原因包含任一关键字（忽略大小写）即命中。 */
    private boolean matchesKeyword(String keyword, String reason) {
        if (!StringUtils.hasText(keyword)) {
            return true;
        }
        String lower = reason.toLowerCase(java.util.Locale.ROOT);
        for (String part : keyword.split(",")) {
            String candidate = part.trim();
            if (!candidate.isEmpty() && lower.contains(candidate.toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 通道级静默：HH:mm 东八区，支持跨天；未配置或开始等于结束视为不静默。 */
    private boolean inQuiet(String startText, String endText) {
        if (!StringUtils.hasText(startText) || !StringUtils.hasText(endText)) {
            return false;
        }
        try {
            LocalTime now = LocalTime.now(EAST8);
            LocalTime start = LocalTime.parse(startText);
            LocalTime end = LocalTime.parse(endText);
            if (start.equals(end)) {
                return false;
            }
            if (start.isBefore(end)) {
                return !now.isBefore(start) && now.isBefore(end);
            }
            return !now.isBefore(start) || now.isBefore(end);
        } catch (java.time.format.DateTimeParseException ex) {
            return false;
        }
    }

    private List<SystemAlertChannel> enabledChannels() {
        return mapper.selectList(Wrappers.<SystemAlertChannel>lambdaQuery()
                .eq(SystemAlertChannel::getEnabled, 1)
                .orderByAsc(SystemAlertChannel::getCreatedAt));
    }

    private boolean send(SystemAlertChannel channel, String title, String content) {
        boolean ok = post(channel.getWebhookUrl(), title, content);
        try {
            SystemAlertChannel patch = new SystemAlertChannel();
            patch.setId(channel.getId());
            patch.setLastSentAt(LocalDateTime.now(ZoneOffset.UTC));
            patch.setLastStatus(ok ? "ok" : "fail");
            mapper.updateById(patch);
        } catch (RuntimeException ex) {
            log.warn("告警通道状态更新失败 id={} error={}", channel.getId(), ex.getMessage());
        }
        return ok;
    }

    private boolean post(String url, String title, String content) {
        try {
            String body = "{\"title\":\"" + escape(title) + "\",\"content\":\"" + escape(content)
                    + "\",\"level\":\"error\"}";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HttpClient.newBuilder()
                    .connectTimeout(TIMEOUT)
                    .build()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            boolean ok = response.statusCode() >= 200 && response.statusCode() < 300;
            if (!ok) {
                log.warn("告警通道发送失败 status={} url={}", response.statusCode(), url);
            }
            return ok;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("告警通道发送被中断 url={}", url);
            return false;
        } catch (Exception ex) {
            log.warn("告警通道发送异常 url={} error={}", url, ex.getMessage());
            return false;
        }
    }

    private SystemAlertChannel requireChannel(String id) {
        SystemAlertChannel channel = StringUtils.hasText(id) ? mapper.selectById(id) : null;
        if (channel == null) {
            throw new BusinessException(ErrorCode.ALERT_CHANNEL_NOT_FOUND);
        }
        return channel;
    }

    private String requireName(SaveAlertChannelRequest request) {
        String name = request == null ? null : trimToNull(request.name());
        if (name == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请填写通道名称");
        }
        if (name.length() > NAME_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "通道名称不能超过 64 个字符");
        }
        return name;
    }

    private String requireUrl(SaveAlertChannelRequest request) {
        String url = request == null ? null : trimToNull(request.webhookUrl());
        if (url == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请填写 Webhook 地址");
        }
        if (url.length() > URL_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Webhook 地址不能超过 500 个字符");
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Webhook 地址需以 http:// 或 https:// 开头");
        }
        return url;
    }

    private String normalizeLevel(String level) {
        String value = trimToNull(level);
        if (value == null) {
            return LEVEL_WARNING;
        }
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        if (!LEVEL_RANK.containsKey(lower)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "接收级别需为 info、warning 或 error");
        }
        return lower;
    }

    private String normalizeKeyword(SaveAlertChannelRequest request) {
        String raw = request == null ? null : trimToNull(request.keyword());
        if (raw == null) {
            return null;
        }
        if (raw.length() > KEYWORD_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "关键字不能超过 200 个字符");
        }
        List<String> parts = Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .distinct()
                .toList();
        if (parts.isEmpty()) {
            return null;
        }
        return String.join(",", parts);
    }

    /** 通道级静默成对校验，返回 [start, end]，两者均为 null 表示不启用。 */
    private String[] normalizeQuiet(SaveAlertChannelRequest request) {
        String start = normalizeTime(request == null ? null : request.quietStart(), "通道静默开始时间");
        String end = normalizeTime(request == null ? null : request.quietEnd(), "通道静默结束时间");
        if ((start == null) != (end == null)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "通道静默时段需同时填写开始与结束时间");
        }
        return new String[]{start, end};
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

    private int enabledOrDefault(SaveAlertChannelRequest request) {
        return request == null || !Boolean.FALSE.equals(request.enabled()) ? 1 : 0;
    }

    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private SystemAlertChannelVO toVo(SystemAlertChannel channel) {
        return new SystemAlertChannelVO(
                channel.getId(),
                channel.getName(),
                channel.getWebhookUrl(),
                channel.getMinLevel(),
                channel.getKeyword(),
                channel.getQuietStart(),
                channel.getQuietEnd(),
                Integer.valueOf(1).equals(channel.getEnabled()),
                channel.getLastSentAt() == null
                        ? null
                        : channel.getLastSentAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                channel.getLastStatus(),
                channel.getCreatedAt() == null
                        ? null
                        : channel.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                channel.getUpdatedAt() == null
                        ? null
                        : channel.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }
}
