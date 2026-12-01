package com.agenthub.user.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * 资料与偏好的取值校验，规则来自契约 §12.1。
 *
 * <p>校验失败一律使用框架层 {@code 400}，不占用业务错误码段。</p>
 */
public final class ProfilePolicy {

    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";
    public static final String MODE_AUTO = "auto";

    private static final Set<String> THEMES = Set.of(THEME_LIGHT, THEME_DARK);
    private static final Set<String> MODES = Set.of(MODE_AUTO, "fast", "deep");
    private static final int NICKNAME_MAX = 64;
    private static final int AVATAR_MAX = 512;

    private ProfilePolicy() {
    }

    /**
     * 昵称去除首尾空白后必须非空。
     */
    public static String requireNickname(String raw) {
        String nickname = raw == null ? "" : raw.trim();
        if (nickname.isEmpty() || nickname.length() > NICKNAME_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "昵称需为 1-64 个字符");
        }
        return nickname;
    }

    /**
     * 头像仅允许 https 绝对地址或站内相对路径，拒绝 {@code //host} 形式的协议相对地址。
     */
    public static String requireAvatar(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty() || url.length() > AVATAR_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "头像地址长度需为 1-512 个字符");
        }
        boolean https = url.startsWith("https://") && url.length() > "https://".length();
        boolean siteRelative = url.startsWith("/") && !url.startsWith("//");
        if (!https && !siteRelative) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "头像仅支持 https 地址或站内相对路径");
        }
        return url;
    }

    public static boolean isValidTheme(String theme) {
        return THEMES.contains(theme);
    }

    public static String requireTheme(String theme) {
        if (!StringUtils.hasText(theme) || !isValidTheme(theme)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "主题仅支持 light 或 dark");
        }
        return theme;
    }

    public static boolean isValidMode(String mode) {
        return MODES.contains(mode);
    }

    public static String requireMode(String mode) {
        if (!StringUtils.hasText(mode) || !isValidMode(mode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "默认模式仅支持 auto、fast、deep");
        }
        return mode;
    }

    public static List<String> requireKbIds(List<String> kbIds) {
        if (kbIds == null) {
            return null;
        }
        List<String> ids = kbIds.stream()
                .map(id -> id == null ? "" : id.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        if (ids.size() > 3) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "默认知识库最多 3 个");
        }
        return ids;
    }
}
