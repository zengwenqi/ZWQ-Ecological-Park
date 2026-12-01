package com.agenthub.common.reconcile;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 一致性对账 SQL，契约见 05 §6.4。
 *
 * <p>向量与 BM25 对账依赖 Python 智能面，暂不在此实现。</p>
 */
@Mapper
public interface ReconciliationMapper {

    /**
     * 删除找不到对应消息版本的引用记录。
     *
     * <p>MySQL 多表 DELETE 不支持 LIMIT，改为单表删除 + 派生表限量。</p>
     */
    @Delete("""
            DELETE FROM citation
            WHERE id IN (SELECT id FROM (SELECT c.id FROM citation c
                                         LEFT JOIN message_version mv ON c.message_version_id = mv.id
                                         WHERE mv.id IS NULL
                                         LIMIT #{limit}) orphan)
            """)
    int deleteOrphanCitations(@Param("limit") int limit);

    /**
     * 按明细重算知识库冗余计数，只更新存在差异的行。
     */
    @Update("""
            UPDATE knowledge_base kb
            SET doc_count = (SELECT COUNT(*) FROM document d
                             WHERE d.kb_id = kb.id AND d.deleted = 0),
                chunk_count = (SELECT COUNT(*) FROM chunk_meta c
                               WHERE c.kb_id = kb.id)
            WHERE kb.deleted = 0
              AND (doc_count <> (SELECT COUNT(*) FROM document d2
                                 WHERE d2.kb_id = kb.id AND d2.deleted = 0)
                OR chunk_count <> (SELECT COUNT(*) FROM chunk_meta c2
                                   WHERE c2.kb_id = kb.id))
            """)
    int recalibrateKnowledgeBaseCounts();
}
