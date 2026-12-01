package com.agenthub.common.util;

import java.security.SecureRandom;

/**
 * ULID 生成器：48 位毫秒时间戳 + 80 位随机数，Crockford Base32 编码为 26 位大写字符串。
 *
 * <p>同一毫秒内通过随机数递增保证单调性，满足契约中主键与 X-Request-Id 的排序需求。
 * 不引入第三方依赖，便于控制运行时体积。</p>
 */
public final class Ulid {

    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private static long lastTimestamp = -1L;
    private static final byte[] lastRandom = new byte[10];

    private Ulid() {
    }

    public static synchronized String generate() {
        long timestamp = System.currentTimeMillis();
        if (timestamp <= lastTimestamp) {
            timestamp = lastTimestamp;
            incrementRandom();
        } else {
            RANDOM.nextBytes(lastRandom);
            lastTimestamp = timestamp;
        }

        char[] chars = new char[26];
        long remaining = timestamp;
        for (int i = 9; i >= 0; i--) {
            chars[i] = ALPHABET[(int) (remaining & 0x1F)];
            remaining >>>= 5;
        }

        int bitPosition = 0;
        for (int i = 10; i < 26; i++) {
            int value = 0;
            for (int bit = 0; bit < 5; bit++) {
                int byteIndex = bitPosition >>> 3;
                int bitIndex = 7 - (bitPosition & 7);
                value = (value << 1) | ((lastRandom[byteIndex] >>> bitIndex) & 1);
                bitPosition++;
            }
            chars[i] = ALPHABET[value];
        }
        return new String(chars);
    }

    private static void incrementRandom() {
        for (int i = lastRandom.length - 1; i >= 0; i--) {
            if (++lastRandom[i] != 0) {
                return;
            }
        }
        // 80 位随机数溢出（概率可忽略）：重新取随机数，仍保证同一毫秒内的单调性由调用方时间戳兜底
        RANDOM.nextBytes(lastRandom);
    }
}
