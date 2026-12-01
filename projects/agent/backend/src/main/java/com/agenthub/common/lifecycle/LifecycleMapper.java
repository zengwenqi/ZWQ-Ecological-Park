package com.agenthub.common.lifecycle;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.user.entity.User;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 生命周期清理专用 SQL，契约见 05 §6.3、§6.4。
 *
 * <p>逻辑删除注解会让 MyBatis-Plus 生成的条件自动附加 {@code deleted=0}，
 * 无法查询或物理删除已软删的行，因此这里全部使用自定义 SQL 绕过逻辑删除。</p>
 */
@Mapper
public interface LifecycleMapper {

    /* ------------------------------ 会话与消息 ------------------------------ */

    @Select("""
            SELECT * FROM conversation
            WHERE deleted = 1 AND deleted_at IS NOT NULL AND deleted_at < #{before}
            ORDER BY deleted_at LIMIT #{limit}
            """)
    List<Conversation> findExpiredConversations(@Param("before") LocalDateTime before,
                                                @Param("limit") int limit);

    @Delete("DELETE FROM citation WHERE message_id IN "
            + "(SELECT id FROM message WHERE conversation_id = #{conversationId})")
    int deleteCitationsOfConversation(@Param("conversationId") String conversationId);

    @Delete("DELETE FROM message_version WHERE message_id IN "
            + "(SELECT id FROM message WHERE conversation_id = #{conversationId})")
    int deleteVersionsOfConversation(@Param("conversationId") String conversationId);

    @Delete("DELETE FROM message WHERE conversation_id = #{conversationId}")
    int deleteMessagesOfConversation(@Param("conversationId") String conversationId);

    @Delete("DELETE FROM conversation WHERE id = #{conversationId}")
    int deleteConversationRow(@Param("conversationId") String conversationId);

    /* -------------------------------- 文档 -------------------------------- */

    @Select("""
            SELECT * FROM document
            WHERE deleted = 1 AND deleted_at IS NOT NULL AND deleted_at < #{before}
            ORDER BY deleted_at LIMIT #{limit}
            """)
    List<Document> findExpiredDocuments(@Param("before") LocalDateTime before,
                                        @Param("limit") int limit);

    @Delete("DELETE FROM chunk_meta WHERE doc_id = #{docId}")
    int deleteChunksOfDocument(@Param("docId") String docId);

    @Delete("DELETE FROM ingest_task WHERE doc_id = #{docId}")
    int deleteTasksOfDocument(@Param("docId") String docId);

    @Delete("DELETE FROM document WHERE id = #{docId}")
    int deleteDocumentRow(@Param("docId") String docId);

    /* -------------------------------- 用户 -------------------------------- */

    @Select("""
            SELECT * FROM user
            WHERE deleted = 1 AND updated_at < #{before}
            ORDER BY updated_at LIMIT #{limit}
            """)
    List<User> findExpiredUsers(@Param("before") LocalDateTime before,
                                @Param("limit") int limit);

    @Delete("DELETE FROM citation WHERE message_id IN "
            + "(SELECT id FROM message WHERE user_id = #{userId})")
    int deleteCitationsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM message_version WHERE message_id IN "
            + "(SELECT id FROM message WHERE user_id = #{userId})")
    int deleteVersionsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM message WHERE user_id = #{userId}")
    int deleteMessagesOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM conversation WHERE user_id = #{userId}")
    int deleteConversationsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM memory_item WHERE user_id = #{userId}")
    int deleteMemoriesOfUser(@Param("userId") String userId);

    @Select("SELECT * FROM document WHERE kb_id IN "
            + "(SELECT id FROM knowledge_base WHERE owner_id = #{userId})")
    List<Document> findDocumentsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM chunk_meta WHERE kb_id IN "
            + "(SELECT id FROM knowledge_base WHERE owner_id = #{userId})")
    int deleteChunksOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM ingest_task WHERE kb_id IN "
            + "(SELECT id FROM knowledge_base WHERE owner_id = #{userId})")
    int deleteTasksOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM document WHERE kb_id IN "
            + "(SELECT id FROM knowledge_base WHERE owner_id = #{userId})")
    int deleteDocumentsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM knowledge_base WHERE owner_id = #{userId}")
    int deleteKnowledgeBasesOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM workflow_node_run WHERE run_id IN "
            + "(SELECT id FROM workflow_run WHERE user_id = #{userId})")
    int deleteNodeRunsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM workflow_run WHERE user_id = #{userId}")
    int deleteWorkflowRunsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM workflow_node WHERE workflow_id IN "
            + "(SELECT id FROM workflow WHERE owner_id = #{userId})")
    int deleteWorkflowNodesOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM workflow WHERE owner_id = #{userId}")
    int deleteWorkflowsOfUser(@Param("userId") String userId);

    @Delete("DELETE FROM user WHERE id = #{userId}")
    int deleteUserRow(@Param("userId") String userId);

    /* ------------------------------ 工作流运行 ------------------------------ */

    @Select("SELECT id FROM workflow_run WHERE created_at < #{before} ORDER BY created_at LIMIT #{limit}")
    List<String> findExpiredRunIds(@Param("before") LocalDateTime before,
                                   @Param("limit") int limit);

    @Delete("DELETE FROM workflow_node_run WHERE run_id = #{runId}")
    int deleteNodeRunsOfRun(@Param("runId") String runId);

    @Delete("DELETE FROM workflow_run WHERE id = #{runId}")
    int deleteRunRow(@Param("runId") String runId);

    /* ------------------------------ 入库任务 ------------------------------ */

    /**
     * 心跳中断的任务（含尚未写入心跳且已超过阈值）重置为 pending，由执行器重新领取。
     */
    @Update("""
            UPDATE ingest_task
            SET status = 'pending', stage = '', progress = 0, locked_by = NULL,
                heartbeat_at = NULL, started_at = NULL, error_code = NULL, error_message = NULL,
                updated_at = #{now}
            WHERE status IN ('parsing', 'chunking', 'embedding', 'indexing')
              AND ((heartbeat_at IS NOT NULL AND heartbeat_at < #{before})
                OR (heartbeat_at IS NULL AND updated_at < #{before}))
            """)
    int resetStaleIngestTasks(@Param("before") LocalDateTime before,
                              @Param("now") LocalDateTime now);

    /* ------------------------------ 保留策略 ------------------------------ */

    /**
     * 在线保留满 180 天的会话（含未删除），到期后按会话删除规则级联清理。
     */
    @Select("""
            SELECT * FROM conversation
            WHERE deleted = 0 AND updated_at < #{before}
            ORDER BY updated_at LIMIT #{limit}
            """)
    List<Conversation> findAgedConversations(@Param("before") LocalDateTime before,
                                             @Param("limit") int limit);

    @Delete("DELETE FROM audit_log WHERE created_at < #{before} ORDER BY created_at LIMIT #{limit}")
    int deleteExpiredAuditLogs(@Param("before") LocalDateTime before,
                               @Param("limit") int limit);

    @Delete("DELETE FROM tool_call_log WHERE created_at < #{before} ORDER BY created_at LIMIT #{limit}")
    int deleteExpiredToolCallLogs(@Param("before") LocalDateTime before,
                                  @Param("limit") int limit);

    @Delete("""
            DELETE FROM ingest_task
            WHERE created_at < #{before} AND status IN ('ready', 'failed', 'cancelled')
            ORDER BY created_at LIMIT #{limit}
            """)
    int deleteExpiredIngestTasks(@Param("before") LocalDateTime before,
                                 @Param("limit") int limit);

    @Delete("DELETE FROM memory_item WHERE created_at < #{before} ORDER BY created_at LIMIT #{limit}")
    int deleteExpiredMemories(@Param("before") LocalDateTime before,
                              @Param("limit") int limit);

    /* ------------------------------ 临时知识库 ------------------------------ */

    @Select("""
            SELECT * FROM knowledge_base
            WHERE deleted = 0 AND kind = 'temp' AND updated_at < #{before}
            ORDER BY updated_at LIMIT #{limit}
            """)
    List<KnowledgeBase> findExpiredTempKnowledgeBases(@Param("before") LocalDateTime before,
                                                      @Param("limit") int limit);

    @Update("UPDATE knowledge_base SET deleted = 1, status = 'deleted', deleted_at = #{now}, "
            + "updated_at = #{now} WHERE id = #{kbId} AND deleted = 0")
    int softDeleteKnowledgeBase(@Param("kbId") String kbId, @Param("now") LocalDateTime now);

    @Update("UPDATE document SET deleted = 1, status = 'deleted', deleted_at = #{now}, "
            + "updated_at = #{now} WHERE kb_id = #{kbId} AND deleted = 0")
    int softDeleteDocumentsOfKb(@Param("kbId") String kbId, @Param("now") LocalDateTime now);

    @Delete("DELETE FROM chunk_meta WHERE kb_id = #{kbId}")
    int deleteChunksOfKb(@Param("kbId") String kbId);

    @Update("""
            UPDATE ingest_task
            SET status = 'cancelled', finished_at = #{now}, updated_at = #{now}
            WHERE kb_id = #{kbId}
              AND status IN ('pending', 'parsing', 'chunking', 'embedding', 'indexing')
            """)
    int cancelTasksOfKb(@Param("kbId") String kbId, @Param("now") LocalDateTime now);
}
