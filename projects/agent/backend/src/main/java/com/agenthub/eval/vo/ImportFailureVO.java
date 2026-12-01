package com.agenthub.eval.vo;

import java.util.List;

/**
 * 批量写入用例的失败明细，{@code line} 为请求内序号或导入文件行号。
 */
public record ImportFailureVO(int line, String error) {
}
