package com.agenthub.workspace.vo;

import java.util.List;

/**
 * 结构化行级 diff：{@code type} 取 eq / add / del，行号从 1 开始，另一侧不存在时为 null。
 */
public record WorkspaceDiffVO(boolean binary,
                              boolean truncated,
                              List<DiffLine> lines) {

    public record DiffLine(String type, Integer oldLine, Integer newLine, String text) {
    }
}
