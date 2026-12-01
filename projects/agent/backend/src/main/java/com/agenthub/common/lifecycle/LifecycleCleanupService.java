package com.agenthub.common.lifecycle;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.auth.service.AuthTokenStore;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.user.entity.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 生命周期清理，契约见 05 §6.3、§6.4。
 *
 * <p>所有操作按「先派生数据、后主记录」的顺序执行，任一步失败下次运行会重复执行，
 * 因此不开启长事务，避免大批量删除长时间持锁。</p>
 */
@Service
public class LifecycleCleanupService {

    private static final Logger log = LoggerFactory.getLogger(LifecycleCleanupService.class);

    /** 软删后物理删除的保留期 */
    static final Duration CONVERSATION_RETENTION = Duration.ofDays(30);
    static final Duration DOCUMENT_RETENTION = Duration.ofDays(30);
    static final Duration USER_RETENTION = Duration.ofDays(30);
    /** 工作流运行记录保留期 */
    static final Duration WORKFLOW_RUN_RETENTION = Duration.ofDays(180);
    /** 在线保留策略，契约 05 §6.6 */
    static final Duration CONVERSATION_ONLINE_RETENTION = Duration.ofDays(180);
    static final Duration AUDIT_LOG_RETENTION = Duration.ofDays(180);
    static final Duration TOOL_CALL_LOG_RETENTION = Duration.ofDays(180);
    static final Duration INGEST_TASK_RETENTION = Duration.ofDays(90);
    static final Duration MEMORY_RETENTION = Duration.ofDays(180);
    /** 临时知识库闲置阈值 */
    static final Duration TEMP_KB_IDLE = Duration.ofHours(24);
    /** 入库任务心跳超时阈值 */
    static final Duration INGEST_STALE = Duration.ofMinutes(5);

    private static final int BATCH = 200;
    private static final int MAX_ROUNDS = 10;

    private final LifecycleMapper lifecycleMapper;
    private final FileStorage fileStorage;
    private final AuthTokenStore authTokenStore;

    public LifecycleCleanupService(LifecycleMapper lifecycleMapper,
                                   FileStorage fileStorage,
                                   AuthTokenStore authTokenStore) {
        this.lifecycleMapper = lifecycleMapper;
        this.fileStorage = fileStorage;
        this.authTokenStore = authTokenStore;
    }

    /**
     * 每日清理：软删满 30 天的会话、文档、用户，以及 180 天前的工作流运行。
     */
    public Report purgeExpired() {
        long startedAt = System.currentTimeMillis();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int conversations = purgeDeletedConversations(now);
        int documents = purgeDeletedDocuments(now);
        int users = purgeDeletedUsers(now);
        int runs = purgeWorkflowRuns(now);
        Report report = new Report(conversations, documents, users, runs,
                System.currentTimeMillis() - startedAt);
        log.info("生命周期清理完成 conversations={} documents={} users={} workflowRuns={} costMs={}",
                conversations, documents, users, runs, report.costMs());
        return report;
    }

    /**
     * 在线保留到期数据，契约 05 §6.6：会话与消息 180 天、审计与工具调用日志 180 天、
     * 入库任务 90 天、记忆 180 天。
     */
    public RetentionReport purgeRetention() {
        long startedAt = System.currentTimeMillis();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int conversations = purgeAgedConversations(now);
        int auditLogs = purgeAuditLogs(now.minus(AUDIT_LOG_RETENTION));
        int toolCallLogs = purgeToolCallLogs(now.minus(TOOL_CALL_LOG_RETENTION));
        int ingestTasks = purgeIngestTasks(now.minus(INGEST_TASK_RETENTION));
        int memories = purgeMemories(now.minus(MEMORY_RETENTION));
        RetentionReport report = new RetentionReport(conversations, auditLogs, toolCallLogs,
                ingestTasks, memories, System.currentTimeMillis() - startedAt);
        log.info("保留策略清理完成 conversations={} auditLogs={} toolCallLogs={} ingestTasks={} memories={} costMs={}",
                conversations, auditLogs, toolCallLogs, ingestTasks, memories, report.costMs());
        return report;
    }

    /**
     * 每小时清理：闲置 24 小时的临时知识库按知识库删除规则软删。
     */
    public int cleanupTempKnowledgeBases() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime before = now.minus(TEMP_KB_IDLE);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<KnowledgeBase> rows = lifecycleMapper.findExpiredTempKnowledgeBases(before, BATCH);
            if (rows.isEmpty()) {
                break;
            }
            for (KnowledgeBase kb : rows) {
                lifecycleMapper.softDeleteKnowledgeBase(kb.getId(), now);
                lifecycleMapper.softDeleteDocumentsOfKb(kb.getId(), now);
                lifecycleMapper.deleteChunksOfKb(kb.getId());
                lifecycleMapper.cancelTasksOfKb(kb.getId(), now);
            }
            removed += rows.size();
            if (rows.size() < BATCH) {
                break;
            }
        }
        if (removed > 0) {
            log.info("临时知识库清理完成 count={}", removed);
        }
        return removed;
    }

    /**
     * 每 5 分钟执行：心跳超时的入库任务重置为 pending，交由执行器重新领取。
     */
    public int resetStaleIngestTasks() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int reset = lifecycleMapper.resetStaleIngestTasks(now.minus(INGEST_STALE), now);
        if (reset > 0) {
            log.info("僵死入库任务重置 count={}", reset);
        }
        return reset;
    }

    private int purgeDeletedConversations(LocalDateTime now) {
        LocalDateTime before = now.minus(CONVERSATION_RETENTION);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<Conversation> rows = lifecycleMapper.findExpiredConversations(before, BATCH);
            if (rows.isEmpty()) {
                break;
            }
            for (Conversation row : rows) {
                purgeConversation(row.getId());
            }
            removed += rows.size();
            if (rows.size() < BATCH) {
                break;
            }
        }
        return removed;
    }

    private void purgeConversation(String conversationId) {
        lifecycleMapper.deleteCitationsOfConversation(conversationId);
        lifecycleMapper.deleteVersionsOfConversation(conversationId);
        lifecycleMapper.deleteMessagesOfConversation(conversationId);
        lifecycleMapper.deleteConversationRow(conversationId);
    }

    private int purgeAgedConversations(LocalDateTime now) {
        LocalDateTime before = now.minus(CONVERSATION_ONLINE_RETENTION);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<Conversation> rows = lifecycleMapper.findAgedConversations(before, BATCH);
            if (rows.isEmpty()) {
                break;
            }
            for (Conversation row : rows) {
                purgeConversation(row.getId());
            }
            removed += rows.size();
            if (rows.size() < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeAuditLogs(LocalDateTime before) {
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int count = lifecycleMapper.deleteExpiredAuditLogs(before, BATCH);
            removed += count;
            if (count < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeToolCallLogs(LocalDateTime before) {
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int count = lifecycleMapper.deleteExpiredToolCallLogs(before, BATCH);
            removed += count;
            if (count < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeIngestTasks(LocalDateTime before) {
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int count = lifecycleMapper.deleteExpiredIngestTasks(before, BATCH);
            removed += count;
            if (count < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeMemories(LocalDateTime before) {
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int count = lifecycleMapper.deleteExpiredMemories(before, BATCH);
            removed += count;
            if (count < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeDeletedDocuments(LocalDateTime now) {
        LocalDateTime before = now.minus(DOCUMENT_RETENTION);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<Document> rows = lifecycleMapper.findExpiredDocuments(before, BATCH);
            if (rows.isEmpty()) {
                break;
            }
            for (Document doc : rows) {
                deleteStorageFile(doc.getStoragePath());
                lifecycleMapper.deleteChunksOfDocument(doc.getId());
                lifecycleMapper.deleteTasksOfDocument(doc.getId());
                lifecycleMapper.deleteDocumentRow(doc.getId());
            }
            removed += rows.size();
            if (rows.size() < BATCH) {
                break;
            }
        }
        return removed;
    }

    private int purgeDeletedUsers(LocalDateTime now) {
        LocalDateTime before = now.minus(USER_RETENTION);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<User> rows = lifecycleMapper.findExpiredUsers(before, BATCH);
            if (rows.isEmpty()) {
                break;
            }
            for (User user : rows) {
                purgeUser(user.getId());
            }
            removed += rows.size();
            if (rows.size() < BATCH) {
                break;
            }
        }
        return removed;
    }

    /**
     * 用户物理删除：会话、消息、引用、记忆、知识库与文档、工作流及运行记录，
     * 最后撤销全部 Refresh Token 并删除账号行。
     */
    private void purgeUser(String userId) {
        try {
            authTokenStore.revokeAllRefreshTokens(userId);
        } catch (RuntimeException ex) {
            log.warn("清理用户令牌失败 userId={}", userId, ex);
        }
        lifecycleMapper.deleteCitationsOfUser(userId);
        lifecycleMapper.deleteVersionsOfUser(userId);
        lifecycleMapper.deleteMessagesOfUser(userId);
        lifecycleMapper.deleteConversationsOfUser(userId);
        lifecycleMapper.deleteMemoriesOfUser(userId);
        for (Document doc : lifecycleMapper.findDocumentsOfUser(userId)) {
            deleteStorageFile(doc.getStoragePath());
        }
        lifecycleMapper.deleteChunksOfUser(userId);
        lifecycleMapper.deleteTasksOfUser(userId);
        lifecycleMapper.deleteDocumentsOfUser(userId);
        lifecycleMapper.deleteKnowledgeBasesOfUser(userId);
        lifecycleMapper.deleteNodeRunsOfUser(userId);
        lifecycleMapper.deleteWorkflowRunsOfUser(userId);
        lifecycleMapper.deleteWorkflowNodesOfUser(userId);
        lifecycleMapper.deleteWorkflowsOfUser(userId);
        lifecycleMapper.deleteUserRow(userId);
        log.info("用户物理删除完成 userId={}", userId);
    }

    private int purgeWorkflowRuns(LocalDateTime now) {
        LocalDateTime before = now.minus(WORKFLOW_RUN_RETENTION);
        int removed = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<String> runIds = lifecycleMapper.findExpiredRunIds(before, BATCH);
            if (runIds.isEmpty()) {
                break;
            }
            for (String runId : runIds) {
                lifecycleMapper.deleteNodeRunsOfRun(runId);
                lifecycleMapper.deleteRunRow(runId);
            }
            removed += runIds.size();
            if (runIds.size() < BATCH) {
                break;
            }
        }
        return removed;
    }

    private void deleteStorageFile(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            return;
        }
        try {
            fileStorage.delete(storagePath);
        } catch (RuntimeException ex) {
            log.warn("清理附件文件失败 path={}", storagePath, ex);
        }
    }

    /**
     * 每日清理结果，便于定时任务日志与单测断言。
     */
    public record Report(int conversations, int documents, int users, int workflowRuns, long costMs) {
    }

    /**
     * 保留策略清理结果，便于定时任务日志与单测断言。
     */
    public record RetentionReport(int conversations, int auditLogs, int toolCallLogs,
                                  int ingestTasks, int memories, long costMs) {
    }
}
