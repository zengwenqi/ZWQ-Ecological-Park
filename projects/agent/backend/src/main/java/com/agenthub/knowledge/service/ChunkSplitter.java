package com.agenthub.knowledge.service;

import java.util.ArrayList;
import java.util.List;

/**
 * 父子分块：父块约 1200 字符用于补全上下文，子块默认 300 字符、重叠 50 字符用于召回。
 *
 * <p>纯函数实现，便于单测；真实入库由 Python 智能面执行，这里保持同样的切分语义。</p>
 */
public final class ChunkSplitter {

    public static final int DEFAULT_PARENT_TARGET = 1200;
    public static final int DEFAULT_CHILD_TARGET = 300;
    public static final int DEFAULT_CHILD_OVERLAP = 50;

    private ChunkSplitter() {
    }

    /**
     * @param level     0 父块、1 子块
     * @param seq       同级序号
     * @param parentSeq 所属父块序号
     * @param charStart 原文起始偏移
     * @param charEnd   原文结束偏移（不含）
     */
    public record Piece(int level, int seq, int parentSeq, String content, int charStart, int charEnd) {
    }

    public static List<Piece> split(String text, int childTarget, int childOverlap) {
        int target = childTarget > 0 ? childTarget : DEFAULT_CHILD_TARGET;
        int overlap = Math.max(0, Math.min(childOverlap, target / 2));
        int step = Math.max(target - overlap, 1);

        List<Piece> pieces = new ArrayList<>();
        int parentSeq = 0;
        int childSeq = 0;
        for (Segment parent : parents(text)) {
            pieces.add(new Piece(0, parentSeq, parentSeq, parent.content(),
                    parent.start(), parent.start() + parent.content().length()));
            String content = parent.content();
            for (int offset = 0; offset < content.length(); offset += step) {
                int end = Math.min(offset + target, content.length());
                String slice = content.substring(offset, end).trim();
                if (!slice.isEmpty()) {
                    pieces.add(new Piece(1, childSeq++, parentSeq, slice,
                            parent.start() + offset, parent.start() + end));
                }
                if (end >= content.length()) {
                    break;
                }
            }
            parentSeq++;
        }
        return pieces;
    }

    private record Segment(String content, int start) {
    }

    /** 按段落聚合父块，避免把一句话切在两个父块之间 */
    private static List<Segment> parents(String text) {
        List<Segment> parents = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentStart = 0;
        int cursor = 0;

        for (String rawLine : text.split("\n")) {
            String line = rawLine.strip();
            int lineStart = cursor;
            cursor += rawLine.length() + 1;
            if (line.isEmpty()) {
                continue;
            }
            if (current.isEmpty()) {
                currentStart = lineStart;
            }
            boolean tooLong = current.length() + line.length() > DEFAULT_PARENT_TARGET;
            if (tooLong && !current.isEmpty()) {
                parents.add(new Segment(current.toString().strip(), currentStart));
                current = new StringBuilder();
                currentStart = lineStart;
            }
            if (!current.isEmpty()) {
                current.append('\n');
            }
            current.append(line);
        }
        if (!current.isEmpty()) {
            parents.add(new Segment(current.toString().strip(), currentStart));
        }
        return parents;
    }
}
