package com.agenthub.common.util;

/**
 * 粗粒度 token 估算：中文约 1 字 1 token，混合文本按 1.8 字符折算。
 *
 * <p>仅在智能面未回传用量时兜底，不参与计费口径的最终判定。</p>
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return Math.max(1, (int) Math.ceil(text.length() / 1.8));
    }
}
