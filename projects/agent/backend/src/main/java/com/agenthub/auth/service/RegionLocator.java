package com.agenthub.auth.service;

import org.lionsoul.ip2region.xdb.Searcher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.StringJoiner;

/**
 * 离线 IP 归属地解析（ip2region 城市级）：把登录 IP 归纳为「中国 · 广东省 · 深圳市」风格。
 *
 * <p>xdb 数据文件随包内置并整体加载进内存，无外部服务依赖；
 * Searcher 按查询创建、无共享可变状态，天然线程安全。
 * 仅用于风控展示与通知文案，非精确地理位置。</p>
 */
@Component
public class RegionLocator {

    private static final String UNKNOWN = "未知";
    private static final String INTERNAL = "内网";

    private final byte[] xdbBuffer;

    public RegionLocator(@Value("classpath:ip2region.xdb") Resource xdbResource) throws IOException {
        try (InputStream in = xdbResource.getInputStream()) {
            this.xdbBuffer = in.readAllBytes();
        }
    }

    /** 归属地展示：内网返回「内网」，解析失败返回「未知」，绝不抛异常阻断登录 */
    public String locate(String ip) {
        if (!StringUtils.hasText(ip)) {
            return UNKNOWN;
        }
        String value = ip.trim();
        if (isInternal(value)) {
            return INTERNAL;
        }
        try {
            String region = Searcher.newWithBuffer(xdbBuffer).search(value);
            return StringUtils.hasText(region) ? format(region) : UNKNOWN;
        } catch (Exception ex) {
            return UNKNOWN;
        }
    }

    /** ip2region 输出「国家|区域|省|市|ISP」，0 表示缺省；取前四段拼接为省市可读展示 */
    private String format(String region) {
        StringJoiner joiner = new StringJoiner(" · ");
        String[] parts = region.split("\\|");
        for (int i = 0; i < 4 && i < parts.length; i++) {
            String part = parts[i].trim();
            if (StringUtils.hasText(part) && !"0".equals(part)) {
                joiner.add(part);
            }
        }
        String formatted = joiner.toString();
        return formatted.isEmpty() ? UNKNOWN : formatted;
    }

    private boolean isInternal(String ip) {
        String value = ip.trim();
        // IPv4-mapped IPv6（::ffff:127.0.0.1）还原为 IPv4 后按 IPv4 规则判断
        if (value.startsWith("::ffff:")) {
            value = value.substring(7);
        }
        if (value.equals("::1") || value.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }
        if (value.startsWith("10.") || value.startsWith("192.168.") || value.startsWith("127.")
                || value.startsWith("169.254.") || value.startsWith("fe80:") || value.startsWith("fe00:")
                || value.startsWith("fc") || value.startsWith("fd")) {
            return true;
        }
        if (value.startsWith("172.")) {
            String[] segments = value.split("\\.");
            if (segments.length == 4) {
                try {
                    int second = Integer.parseInt(segments[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }
}
