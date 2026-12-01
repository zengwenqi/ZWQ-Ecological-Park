package com.agenthub.memory.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MemoryExtractorTest {

    @Test
    void extractsPersonalFact() {
        List<MemoryExtractor.Extracted> items = MemoryExtractor.extract("我的职业是产品经理。");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).type()).isEqualTo("fact");
        assertThat(items.get(0).key()).isEqualTo("职业");
        assertThat(items.get(0).confidence()).isEqualTo(0.90);
    }

    @Test
    void extractsPreferenceWithStyleKey() {
        List<MemoryExtractor.Extracted> items = MemoryExtractor.extract("以后请用简洁的方式回答我。");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).type()).isEqualTo("preference");
        assertThat(items.get(0).key()).isEqualTo("回答风格");
    }

    @Test
    void extractsConstraint() {
        List<MemoryExtractor.Extracted> items = MemoryExtractor.extract("请不要在回答里加表情符号。");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).type()).isEqualTo("constraint");
        assertThat(items.get(0).key()).isEqualTo("交流约束");
    }

    @Test
    void ignoresNeutralQuestion() {
        assertThat(MemoryExtractor.extract("员工出差住宿标准是多少")).isEmpty();
        assertThat(MemoryExtractor.extract("   ")).isEmpty();
        assertThat(MemoryExtractor.extract(null)).isEmpty();
    }

    @Test
    void deduplicatesSameClauseAndCapsItems() {
        List<MemoryExtractor.Extracted> items = MemoryExtractor.extract(
                "我的名字是小李。我的名字是小李。我喜欢表格。我必须使用中文。以后请用 Markdown。");
        assertThat(items).hasSizeLessThanOrEqualTo(3);
        assertThat(items).extracting(MemoryExtractor.Extracted::value).doesNotHaveDuplicates();
    }
}
