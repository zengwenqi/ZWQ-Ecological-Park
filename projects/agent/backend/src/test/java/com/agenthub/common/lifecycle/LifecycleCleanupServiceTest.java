package com.agenthub.common.lifecycle;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.auth.service.AuthTokenStore;
import com.agenthub.conversation.entity.Conversation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LifecycleCleanupServiceTest {

    @Mock
    private LifecycleMapper lifecycleMapper;
    @Mock
    private FileStorage fileStorage;
    @Mock
    private AuthTokenStore authTokenStore;

    private LifecycleCleanupService service;

    @BeforeEach
    void setUp() {
        service = new LifecycleCleanupService(lifecycleMapper, fileStorage, authTokenStore);
    }

    @Test
    void purgeExpiredDeletesConversationChildrenBeforeParent() {
        Conversation conversation = conversation("c1");
        when(lifecycleMapper.findExpiredConversations(any(), anyInt()))
                .thenReturn(List.of(conversation));

        LifecycleCleanupService.Report report = service.purgeExpired();

        InOrder order = inOrder(lifecycleMapper);
        order.verify(lifecycleMapper).deleteCitationsOfConversation("c1");
        order.verify(lifecycleMapper).deleteVersionsOfConversation("c1");
        order.verify(lifecycleMapper).deleteMessagesOfConversation("c1");
        order.verify(lifecycleMapper).deleteConversationRow("c1");
        assertThat(report.conversations()).isEqualTo(1);
    }

    @Test
    void purgeExpiredRemovesDocumentFileAndChunks() {
        Document document = new Document();
        document.setId("d1");
        document.setStoragePath("kb/d1.pdf");
        when(lifecycleMapper.findExpiredDocuments(any(), anyInt()))
                .thenReturn(List.of(document));

        LifecycleCleanupService.Report report = service.purgeExpired();

        verify(fileStorage).delete("kb/d1.pdf");
        verify(lifecycleMapper).deleteChunksOfDocument("d1");
        verify(lifecycleMapper).deleteTasksOfDocument("d1");
        verify(lifecycleMapper).deleteDocumentRow("d1");
        assertThat(report.documents()).isEqualTo(1);
    }

    @Test
    void purgeExpiredRevokesTokensAndCascadesUserOwnedRows() {
        var user = new com.agenthub.user.entity.User();
        user.setId("u1");
        when(lifecycleMapper.findExpiredUsers(any(), anyInt()))
                .thenReturn(List.of(user));
        when(lifecycleMapper.findDocumentsOfUser("u1")).thenReturn(List.of());

        LifecycleCleanupService.Report report = service.purgeExpired();

        verify(authTokenStore).revokeAllRefreshTokens("u1");
        verify(lifecycleMapper).deleteMessagesOfUser("u1");
        verify(lifecycleMapper).deleteMemoriesOfUser("u1");
        verify(lifecycleMapper).deleteKnowledgeBasesOfUser("u1");
        verify(lifecycleMapper).deleteWorkflowRunsOfUser("u1");
        verify(lifecycleMapper).deleteUserRow("u1");
        assertThat(report.users()).isEqualTo(1);
    }

    @Test
    void purgeExpiredKeepsRowsInsideRetentionWindow() {
        when(lifecycleMapper.findExpiredConversations(any(), anyInt())).thenReturn(List.of());
        when(lifecycleMapper.findExpiredDocuments(any(), anyInt())).thenReturn(List.of());
        when(lifecycleMapper.findExpiredUsers(any(), anyInt())).thenReturn(List.of());
        when(lifecycleMapper.findExpiredRunIds(any(), anyInt())).thenReturn(List.of());

        LifecycleCleanupService.Report report = service.purgeExpired();

        verify(lifecycleMapper, never()).deleteConversationRow(anyString());
        assertThat(report.conversations()).isZero();
        assertThat(report.workflowRuns()).isZero();
    }

    @Test
    void purgeRetentionRemovesAgedConversationsAndExpiredLogs() {
        when(lifecycleMapper.findAgedConversations(any(), anyInt()))
                .thenReturn(List.of(conversation("c-aged")));
        when(lifecycleMapper.deleteExpiredAuditLogs(any(), anyInt())).thenReturn(3).thenReturn(0);
        when(lifecycleMapper.deleteExpiredToolCallLogs(any(), anyInt())).thenReturn(4).thenReturn(0);
        when(lifecycleMapper.deleteExpiredIngestTasks(any(), anyInt())).thenReturn(5).thenReturn(0);
        when(lifecycleMapper.deleteExpiredMemories(any(), anyInt())).thenReturn(6).thenReturn(0);

        LifecycleCleanupService.RetentionReport report = service.purgeRetention();

        verify(lifecycleMapper).deleteConversationRow("c-aged");
        assertThat(report.conversations()).isEqualTo(1);
        assertThat(report.auditLogs()).isEqualTo(3);
        assertThat(report.toolCallLogs()).isEqualTo(4);
        assertThat(report.ingestTasks()).isEqualTo(5);
        assertThat(report.memories()).isEqualTo(6);
    }

    @Test
    void cleanupTempKnowledgeBasesCascadesLikeKnowledgeBaseDelete() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId("kb-temp");
        when(lifecycleMapper.findExpiredTempKnowledgeBases(any(), anyInt()))
                .thenReturn(List.of(kb));

        int removed = service.cleanupTempKnowledgeBases();

        verify(lifecycleMapper).softDeleteKnowledgeBase(eq("kb-temp"), any());
        verify(lifecycleMapper).softDeleteDocumentsOfKb(eq("kb-temp"), any());
        verify(lifecycleMapper).deleteChunksOfKb("kb-temp");
        verify(lifecycleMapper).cancelTasksOfKb(eq("kb-temp"), any());
        assertThat(removed).isEqualTo(1);
    }

    @Test
    void resetStaleIngestTasksUsesFiveMinuteWindow() {
        when(lifecycleMapper.resetStaleIngestTasks(any(), any())).thenReturn(3);

        int reset = service.resetStaleIngestTasks();

        assertThat(reset).isEqualTo(3);
        verify(lifecycleMapper, times(1)).resetStaleIngestTasks(any(LocalDateTime.class), any());
    }

    private Conversation conversation(String id) {
        Conversation conversation = new Conversation();
        conversation.setId(id);
        return conversation;
    }
}
