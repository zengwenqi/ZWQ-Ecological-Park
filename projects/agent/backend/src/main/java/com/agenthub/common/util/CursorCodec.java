package com.agenthub.common.util;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * 分页游标编解码：{@code v1:{key}:{毫秒时间戳}:{id}} 的 URL 安全 Base64。
 *
 * <p>采用键集游标而非 offset，避免翻页期间新数据写入导致的重复或漏行。
 * {@code key} 用于承载排序维度（如会话的置顶标记），不同列表互不串用。
 * 解析失败一律视为“从头开始”，由调用方按无游标处理。</p>
 */
public final class CursorCodec {

    private static final String VERSION = "v1";
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,8}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private CursorCodec() {
    }

    public record Cursor(String key, long timestampMillis, String id) {

        public LocalDateTime toUtcLocalDateTime() {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(timestampMillis), ZoneOffset.UTC);
        }

        public boolean flag() {
            return key.endsWith("1");
        }
    }

    public static String encode(String key, LocalDateTime time, String id) {
        return encodeMillis(key, time.toInstant(ZoneOffset.UTC).toEpochMilli(), id);
    }

    public static String encodeMillis(String key, long millis, String id) {
        String raw = VERSION + ":" + key + ":" + millis + ":" + id;
        return ENCODER.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @return 解析结果；格式非法时返回 {@code null}
     */
    public static Cursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String raw = new String(DECODER.decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", 4);
            if (parts.length != 4 || !VERSION.equals(parts[0]) || !KEY_PATTERN.matcher(parts[1]).matches()) {
                return null;
            }
            long millis = Long.parseLong(parts[2]);
            if (parts[3].isBlank()) {
                return null;
            }
            return new Cursor(parts[1], millis, parts[3]);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
