package com.agenthub.knowledge.agent;

import java.util.List;

/**
 * 召回调试查询，字段与 docs/05 §13.4 I-07 请求体一致。
 */
public record RetrievalQuery(String traceId, String userId, List<String> kbIds, String query, int topK) {
}
