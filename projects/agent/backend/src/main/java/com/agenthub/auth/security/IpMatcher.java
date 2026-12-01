package com.agenthub.auth.security;

import java.util.List;
import java.util.Locale;

/**
 * 个人访问令牌的 IP 白名单匹配，支持单 IP 与 IPv4 CIDR。
 *
 * <p>仅使用请求的对端地址，不信任可伪造的转发头；为空规则表示不限制来源。</p>
 */
public final class IpMatcher {

    private IpMatcher() {
    }

    /** 规则是否合法：IPv4、IPv4 CIDR 或 IPv6 精确地址。 */
    public static boolean isValidRule(String rule) {
        if (rule == null || rule.isBlank()) {
            return false;
        }
        String value = rule.trim();
        int slash = value.indexOf('/');
        if (slash >= 0) {
            if (value.indexOf('/', slash + 1) >= 0) {
                return false;
            }
            Long ip = parseIpv4(value.substring(0, slash));
            if (ip == null) {
                return false;
            }
            try {
                int prefix = Integer.parseInt(value.substring(slash + 1));
                return prefix >= 0 && prefix <= 32;
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        if (parseIpv4(value) != null) {
            return true;
        }
        // IPv6 仅支持精确匹配，避免引入复杂的前缀换算
        return value.contains(":") && value.matches("^[0-9a-fA-F:]+$");
    }

    /** 对端地址是否命中任一规则；规则为空表示放行。 */
    public static boolean matches(String remoteIp, List<String> rules) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        if (remoteIp == null || remoteIp.isBlank()) {
            return false;
        }
        String address = remoteIp.trim();
        Long ipValue = parseIpv4(address);
        boolean loopback = isLoopback(address);
        for (String raw : rules) {
            // 本机调试：127.0.0.1 与 ::1 视为同一来源
            if (loopback && isLoopback(raw)) {
                return true;
            }
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String rule = raw.trim();
            int slash = rule.indexOf('/');
            if (slash >= 0) {
                Long network = parseIpv4(rule.substring(0, slash));
                if (network == null || ipValue == null) {
                    continue;
                }
                int prefix;
                try {
                    prefix = Integer.parseInt(rule.substring(slash + 1));
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (prefix < 0 || prefix > 32) {
                    continue;
                }
                long mask = prefix == 0 ? 0 : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
                if ((ipValue & mask) == (network & mask)) {
                    return true;
                }
                continue;
            }
            Long single = parseIpv4(rule);
            if (single != null) {
                if (single.equals(ipValue)) {
                    return true;
                }
            } else if (rule.equalsIgnoreCase(address)) {
                return true;
            }
        }
        return false;
    }

    /** 将 IPv4 点分地址解析为无符号 32 位值，非法返回 null。 */
    static Long parseIpv4(String value) {
        if (value == null) {
            return null;
        }
        String[] parts = value.trim().split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        long result = 0;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3 || !part.matches("\\d+")) {
                return null;
            }
            int octet;
            try {
                octet = Integer.parseInt(part);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (octet < 0 || octet > 255) {
                return null;
            }
            result = (result << 8) | octet;
        }
        return result & 0xFFFFFFFFL;
    }

    /** 判断 IPv6 回环地址，便于本地调试时放行。 */
    public static boolean isLoopback(String address) {
        if (address == null) {
            return false;
        }
        String value = address.trim().toLowerCase(Locale.ROOT);
        return "127.0.0.1".equals(value) || "::1".equals(value) || "0:0:0:0:0:0:0:1".equals(value);
    }
}
