package com.agenthub.conversation.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TitleSummarizerTest {

    @Test
    void keepsShortQuestionAsIs() {
        assertThat(TitleSummarizer.summarize("如何申请差旅报销？")).isEqualTo("如何申请差旅报销？");
    }

    @Test
    void stripsMarkdownAndCollapsesWhitespace() {
        assertThat(TitleSummarizer.summarize("### 帮我总结\n\n- 报销制度\n- 审批流程"))
                .isEqualTo("帮我总结 报销制度 审批流程");
    }

    @Test
    void truncatesLongContentWithEllipsis() {
        String title = TitleSummarizer.summarize("请帮我对比三个候选方案的优劣并给出最终建议，同时说明风险点和回滚策略");
        assertThat(title).hasSize(31).endsWith("…");
    }

    @Test
    void fallsBackToDefaultWhenEmpty() {
        assertThat(TitleSummarizer.summarize("   ")).isEqualTo(ConversationService.DEFAULT_TITLE);
        assertThat(TitleSummarizer.summarize(null)).isEqualTo(ConversationService.DEFAULT_TITLE);
    }
}
