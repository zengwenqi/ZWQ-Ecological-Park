package com.agenthub.knowledge.vo;

import java.util.List;

/**
 * 批量上传结果，部分失败不影响其他文件。
 */
public record UploadResultVO(List<UploadItemVO> items, int accepted, int rejected) {
}
