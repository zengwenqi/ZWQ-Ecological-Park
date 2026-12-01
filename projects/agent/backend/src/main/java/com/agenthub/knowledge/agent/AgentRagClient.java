package com.agenthub.knowledge.agent;

import com.agenthub.knowledge.vo.RetrievalDebugVO;

/**
 * 智能面 RAG 客户端：召回调试（I-07）与向量入库索引。
 *
 * <p>由 {@code agenthub.agent.rag-enabled=true} 时装配；关闭时控制面走本地关键词模拟。</p>
 */
public interface AgentRagClient {

    /** 调用 I-07，返回四阶段召回结果。 */
    RetrievalDebugVO debug(RetrievalQuery query);

    /** 触发文档向量化与索引写入，返回实际写入的切片数。 */
    IndexResult index(String docId, String kbId, int indexVersion, String traceId);

    record IndexResult(int chunkCount, String collection) {
    }
}
