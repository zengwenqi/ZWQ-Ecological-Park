package com.agenthub.blog.service;

import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 评论敏感词过滤：先做最朴素的关键词命中，命中即拒绝发布。
 * 词表后续可迁到配置中心或数据库，接口保持不变。
 */
@Component
public class SensitiveWordFilter {

    private static final List<String> WORDS = List.of(
            "傻逼", "傻b", "操你", "草泥马", "尼玛", "妈的", "狗日的",
            "代开发票", "加微信", "博彩", "赌博", "办证", "刷单", "返利",
            "法轮", "六合彩", "裸聊", "色情", "约炮"
    );

    /** 命中敏感词时返回命中的词，否则返回 null。 */
    public String hit(String content) {
        String lower = content.toLowerCase(Locale.ROOT);
        for (String word : WORDS) {
            if (lower.contains(word)) {
                return word;
            }
        }
        return null;
    }
}
