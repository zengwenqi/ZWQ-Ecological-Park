package com.agenthub.search;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 全局搜索查询，只做本人数据的标题与正文模糊匹配。
 *
 * <p>数据量级较小，使用 LIKE 直查；后续如需分词检索可替换为全文索引，接口不变。</p>
 */
@Mapper
public interface SearchMapper {

    @Select("""
            SELECT 'conversation' AS type, c.id AS id, c.title AS title,
                   COALESCE(c.summary, '') AS snippet, c.id AS conversationId,
                   NULL AS kbId, c.updated_at AS updatedAt
            FROM conversation c
            WHERE c.user_id = #{userId} AND c.deleted = 0
              AND c.title LIKE CONCAT('%', #{keyword}, '%')
            ORDER BY c.updated_at DESC
            LIMIT #{limit}
            """)
    List<SearchRow> searchConversations(@Param("userId") String userId,
                                        @Param("keyword") String keyword,
                                        @Param("limit") int limit);

    @Select("""
            SELECT 'message' AS type, m.id AS id, c.title AS title,
                   m.content AS snippet, m.conversation_id AS conversationId,
                   NULL AS kbId, m.created_at AS updatedAt
            FROM message m
            JOIN conversation c ON m.conversation_id = c.id
            WHERE m.user_id = #{userId} AND m.deleted = 0 AND c.deleted = 0
              AND m.content LIKE CONCAT('%', #{keyword}, '%')
            ORDER BY m.created_at DESC
            LIMIT #{limit}
            """)
    List<SearchRow> searchMessages(@Param("userId") String userId,
                                   @Param("keyword") String keyword,
                                   @Param("limit") int limit);

    @Select("""
            SELECT 'document' AS type, d.id AS id, d.name AS title,
                   '' AS snippet, NULL AS conversationId,
                   d.kb_id AS kbId, d.updated_at AS updatedAt
            FROM document d
            JOIN knowledge_base kb ON d.kb_id = kb.id
            WHERE kb.owner_id = #{userId} AND kb.deleted = 0 AND d.deleted = 0
              AND d.name LIKE CONCAT('%', #{keyword}, '%')
            ORDER BY d.updated_at DESC
            LIMIT #{limit}
            """)
    List<SearchRow> searchDocuments(@Param("userId") String userId,
                                    @Param("keyword") String keyword,
                                    @Param("limit") int limit);
}
