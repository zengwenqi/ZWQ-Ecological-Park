package com.agenthub.knowledge.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkSplitterTest {

    @Test
    void splitProducesParentAndChildPieces() {
        String text = "第一段内容，介绍报销流程。\n\n第二段内容，说明住宿标准。";

        List<ChunkSplitter.Piece> pieces = ChunkSplitter.split(text, 10, 0);

        assertThat(pieces).isNotEmpty();
        ChunkSplitter.Piece parent = pieces.get(0);
        assertThat(parent.level()).isZero();
        assertThat(parent.parentSeq()).isZero();
        assertThat(parent.content()).contains("第一段内容");

        List<ChunkSplitter.Piece> children = pieces.stream().filter(piece -> piece.level() == 1).toList();
        assertThat(children).hasSizeGreaterThanOrEqualTo(2);
        assertThat(children).allSatisfy(child -> {
            assertThat(child.content().length()).isLessThanOrEqualTo(10);
            assertThat(child.charStart()).isLessThan(child.charEnd());
        });
        assertThat(children.get(0).parentSeq()).isZero();
    }

    @Test
    void childWindowsSlideWithOverlap() {
        String text = "abcdefghij";

        List<ChunkSplitter.Piece> pieces = ChunkSplitter.split(text, 4, 2);

        List<ChunkSplitter.Piece> children = pieces.stream().filter(piece -> piece.level() == 1).toList();
        assertThat(children).hasSize(4);
        assertThat(children.get(0).content()).isEqualTo("abcd");
        assertThat(children.get(1).content()).isEqualTo("cdef");
        assertThat(children.get(3).content()).isEqualTo("ghij");
    }

    @Test
    void parentBlocksSplitWhenExceedingTarget() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            text.append("行").append(i).append("的内容用于填充父块长度，保持可读性。\n");
        }

        List<ChunkSplitter.Piece> pieces = ChunkSplitter.split(text.toString(), 300, 50);

        long parents = pieces.stream().filter(piece -> piece.level() == 0).count();
        assertThat(parents).isGreaterThan(1);
        assertThat(pieces.stream().filter(piece -> piece.level() == 0))
                .allSatisfy(parent -> assertThat(parent.content().length())
                        .isLessThanOrEqualTo(ChunkSplitter.DEFAULT_PARENT_TARGET));
    }

    @Test
    void blankTextReturnsEmptyPieces() {
        assertThat(ChunkSplitter.split("   \n\n  ", 300, 50)).isEmpty();
    }
}
