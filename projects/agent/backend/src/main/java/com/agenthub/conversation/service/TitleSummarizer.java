package com.agenthub.conversation.service;

import java.util.regex.Pattern;

/**
 * 会话标题生成：取首轮问题的可读摘要，规则实现。
 *
 * <p>接入 Python 智能面后可替换为模型生成，本类保持纯函数便于单测。</p>
 */
public final class TitleSummarizer {

    /** 标题长度上限，超出截断并补省略号 */
    private static final int TITLE_MAX = 30;

    private static final Pattern BLOCK_MARKER =
            Pattern.compile("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+[.)])\\s+");
    private static final Pattern WHITESPACE = Pattern.compile("[\\r\\n\\t ]+");

    private TitleSummarizer() {
    }

    public static String summarize(String content) {
        if (content == null) {
            return ConversationService.DEFAULT_TITLE;
        }
        String text = BLOCK_MARKER.matcher(content).replaceAll("")
                .replace("**", "")
                .replace("`", "");
        text = WHITESPACE.matcher(text).replaceAll(" ").trim();
        if (text.isEmpty()) {
            return ConversationService.DEFAULT_TITLE;
        }
        if (text.length() <= TITLE_MAX) {
            return text;
        }
        return text.substring(0, TITLE_MAX).trim() + "…";
    }
}
