package com.agenthub.workspace.service;

import com.agenthub.workspace.vo.WorkspaceDiffVO;
import com.github.difflib.DiffUtils;
import com.github.difflib.patch.AbstractDelta;

import java.util.ArrayList;
import java.util.List;

/**
 * 纯文本行级 diff：服务端生成结构化结果，前端只负责渲染。
 */
final class TextDiff {

    /** 超过该行数时只回统计，不再下发逐行内容，避免大文件把响应撑爆 */
    static final int MAX_DIFF_LINES = 4000;

    record Stats(int additions, int deletions) {
    }

    record Result(boolean truncated, List<WorkspaceDiffVO.DiffLine> lines, Stats stats) {
    }

    private TextDiff() {
    }

    static Stats stats(String base, String current) {
        List<String> oldLines = split(base);
        List<String> newLines = split(current);
        if (oldLines.size() > MAX_DIFF_LINES || newLines.size() > MAX_DIFF_LINES) {
            return new Stats(Math.max(0, newLines.size() - oldLines.size()),
                    Math.max(0, oldLines.size() - newLines.size()));
        }
        return count(oldLines, newLines);
    }

    static Result diff(String base, String current) {
        List<String> oldLines = split(base);
        List<String> newLines = split(current);
        Stats stats = oldLines.size() > MAX_DIFF_LINES || newLines.size() > MAX_DIFF_LINES
                ? new Stats(Math.max(0, newLines.size() - oldLines.size()),
                        Math.max(0, oldLines.size() - newLines.size()))
                : count(oldLines, newLines);
        if (oldLines.size() > MAX_DIFF_LINES || newLines.size() > MAX_DIFF_LINES) {
            return new Result(true, List.of(), stats);
        }

        List<WorkspaceDiffVO.DiffLine> lines = new ArrayList<>();
        int oldCursor = 0;
        int newCursor = 0;
        for (AbstractDelta<String> delta : deltas(oldLines, newLines)) {
            int srcPos = delta.getSource().getPosition();
            int tgtPos = delta.getTarget().getPosition();
            while (oldCursor < srcPos && newCursor < tgtPos
                    && oldCursor < oldLines.size() && newCursor < newLines.size()) {
                lines.add(new WorkspaceDiffVO.DiffLine("eq", oldCursor + 1, newCursor + 1,
                        oldLines.get(oldCursor)));
                oldCursor++;
                newCursor++;
            }
            for (String text : delta.getSource().getLines()) {
                lines.add(new WorkspaceDiffVO.DiffLine("del", oldCursor + 1, null, text));
                oldCursor++;
            }
            for (String text : delta.getTarget().getLines()) {
                lines.add(new WorkspaceDiffVO.DiffLine("add", null, newCursor + 1, text));
                newCursor++;
            }
        }
        while (oldCursor < oldLines.size() && newCursor < newLines.size()) {
            lines.add(new WorkspaceDiffVO.DiffLine("eq", oldCursor + 1, newCursor + 1,
                    oldLines.get(oldCursor)));
            oldCursor++;
            newCursor++;
        }
        while (oldCursor < oldLines.size()) {
            lines.add(new WorkspaceDiffVO.DiffLine("del", oldCursor + 1, null, oldLines.get(oldCursor)));
            oldCursor++;
        }
        while (newCursor < newLines.size()) {
            lines.add(new WorkspaceDiffVO.DiffLine("add", null, newCursor + 1, newLines.get(newCursor)));
            newCursor++;
        }
        return new Result(false, lines, stats);
    }

    private static Stats count(List<String> oldLines, List<String> newLines) {
        int additions = 0;
        int deletions = 0;
        for (AbstractDelta<String> delta : deltas(oldLines, newLines)) {
            deletions += delta.getSource().getLines().size();
            additions += delta.getTarget().getLines().size();
        }
        return new Stats(additions, deletions);
    }

    private static List<AbstractDelta<String>> deltas(List<String> oldLines, List<String> newLines) {
        return DiffUtils.diff(oldLines, newLines).getDeltas();
    }

    /** 按行切分，忽略末尾换行产生的空行，兼容 CRLF */
    static List<String> split(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        String[] parts = text.split("\n", -1);
        int length = parts.length;
        if (length > 0 && parts[length - 1].isEmpty()) {
            length--;
        }
        List<String> lines = new ArrayList<>(Math.max(length, 0));
        for (int index = 0; index < length; index++) {
            String line = parts[index];
            lines.add(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
        }
        return lines;
    }
}
