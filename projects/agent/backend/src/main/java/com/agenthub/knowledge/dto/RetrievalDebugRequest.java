package com.agenthub.knowledge.dto;

import java.util.List;

/**
 * 召回调试请求，见 05 §12.3 {@code POST /knowledge-bases/{id}/retrieval-debug}。
 *
 * <p>参数校验放在服务层：空查询返回 {@code 30028}、topK 越界返回 {@code 30026}，
 * 与契约错误码保持一致，而不是落到框架层 400。</p>
 */
public record RetrievalDebugRequest(String query, Integer topK, List<String> kbIds) {
}
