package com.agenthub.conversation.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.conversation.dto.CreateConversationShareRequest;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.ConversationShare;
import com.agenthub.conversation.entity.ConversationShareView;
import com.agenthub.conversation.mapper.ConversationShareMapper;
import com.agenthub.conversation.mapper.ConversationShareViewMapper;
import com.agenthub.conversation.mapper.ShareViewRows;
import com.agenthub.conversation.vo.ConversationShareVO;
import com.agenthub.conversation.vo.ShareSourceTrendVO;
import com.agenthub.conversation.vo.ShareStatsVO;
import com.agenthub.conversation.vo.SharedConversationVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 会话分享创建、限额、撤销与匿名访问校验用例，契约见 05 §12.23。
 */
class ConversationShareServiceTest {

    private final ConversationShareMapper shareMapper = mock(ConversationShareMapper.class);
    private final ConversationShareViewMapper viewMapper = mock(ConversationShareViewMapper.class);
    private final ConversationService conversationService = mock(ConversationService.class);
    private final MessageService messageService = mock(MessageService.class);
    private final ConversationShareService service =
            new ConversationShareService(shareMapper, viewMapper, conversationService, messageService);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ConversationShare.class);
        TableInfoHelper.initTableInfo(assistant, ConversationShareView.class);
    }

    @Test
    void createShouldGenerateTokenAndUrl() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        conversation.setTitle("报销制度讨论");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(0L).when(shareMapper).selectCount(any());

        ConversationShareVO vo = service.create("u1", "c1",
                new CreateConversationShareRequest(7, null));

        assertNotNull(vo.token());
        assertEquals("/shared/" + vo.token(), vo.url());
        assertEquals("报销制度讨论", vo.title());
        assertNotNull(vo.expiresAt());
        assertTrue(vo.active());
        assertFalse(vo.revoked());
        verify(shareMapper).insert(any(ConversationShare.class));
    }

    @Test
    void permanentShareShouldHaveNoExpiry() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        conversation.setTitle("标题");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(0L).when(shareMapper).selectCount(any());

        ConversationShareVO vo = service.create("u1", "c1",
                new CreateConversationShareRequest(0, "自定义标题"));

        assertEquals("自定义标题", vo.title());
        assertEquals(null, vo.expiresAt());
    }

    @Test
    void createShouldRejectBeyondActiveLimit() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(10L).when(shareMapper).selectCount(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create("u1", "c1", new CreateConversationShareRequest(7, null)));

        assertEquals(ErrorCode.SHARE_LIMIT, ex.getErrorCode());
        verify(shareMapper, never()).insert(any(ConversationShare.class));
    }

    @Test
    void createShouldRejectInvalidExpires() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(0L).when(shareMapper).selectCount(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create("u1", "c1", new CreateConversationShareRequest(400, null)));

        assertEquals(ErrorCode.BAD_REQUEST, ex.getErrorCode());
    }

    @Test
    void revokeShouldMarkShareRevoked() {
        ConversationShare share = new ConversationShare();
        share.setId("s1");
        share.setConversationId("c1");
        share.setOwnerId("u1");
        share.setToken("tok");
        share.setRevoked(0);
        share.setViewCount(0);
        share.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        doReturn(share).when(shareMapper).selectOne(any());

        ConversationShareVO vo = service.revoke("u1", "s1");

        assertTrue(vo.revoked());
        assertFalse(vo.active());
        verify(shareMapper).update(any(), any());
    }

    @Test
    void revokeUnknownShareShouldFail() {
        doReturn(null).when(shareMapper).selectOne(any());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.revoke("u1", "s1"));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void viewRevokedTokenShouldFail() {
        doReturn(share(1, null)).when(shareMapper).selectOne(any());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.view("tok"));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
        verify(messageService, never()).exportAll(any(), any());
    }

    @Test
    void viewExpiredTokenShouldFail() {
        doReturn(share(0, LocalDateTime.now(ZoneOffset.UTC).minusHours(1)))
                .when(shareMapper).selectOne(any());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.view("tok"));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void viewActiveTokenShouldReturnReadOnlyContent() {
        doReturn(share(0, LocalDateTime.now(ZoneOffset.UTC).plusDays(1)))
                .when(shareMapper).selectOne(any());
        doReturn(List.of()).when(messageService).exportAll("u1", "c1");

        SharedConversationVO vo = service.view("tok");

        assertEquals("标题", vo.title());
        assertEquals(0, vo.messageCount());
        assertEquals(1, vo.viewCount());
        verify(shareMapper).update(any(), any());
        verify(viewMapper).insert(any(ConversationShareView.class));
    }

    @Test
    void statsShouldReturnZeroFilledSeries() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(share(0, null)).when(shareMapper).selectOne(any());
        doReturn(List.of()).when(viewMapper).daily(any(), any());
        doReturn(0L).when(viewMapper).selectCount(any());
        doReturn(0L).when(viewMapper).distinctVisitors(any());
        doReturn(null).when(viewMapper).selectOne(any());

        ShareStatsVO stats = service.stats("u1", "c1", "s1", 7);

        assertEquals(7, stats.days().size());
        assertEquals(0, stats.todayViews());
        assertEquals(0, stats.totalViews());
        assertEquals(null, stats.lastViewedAt());
    }

    @Test
    void statsShouldLimitWindowToThirtyDays() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(share(0, null)).when(shareMapper).selectOne(any());
        doReturn(List.of()).when(viewMapper).daily(any(), any());
        doReturn(0L).when(viewMapper).selectCount(any());
        doReturn(0L).when(viewMapper).distinctVisitors(any());
        doReturn(null).when(viewMapper).selectOne(any());

        assertEquals(30, service.stats("u1", "c1", "s1", 90).days().size());
        assertEquals(1, service.stats("u1", "c1", "s1", 0).days().size());
    }

    @Test
    void statsUnknownShareShouldFail() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(null).when(shareMapper).selectOne(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.stats("u1", "c1", "missing", 7));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void viewShouldHideConversationGone() {
        doReturn(share(0, null)).when(shareMapper).selectOne(any());
        doThrow(new BusinessException(ErrorCode.CONVERSATION_NOT_FOUND))
                .when(messageService).exportAll("u1", "c1");

        BusinessException ex = assertThrows(BusinessException.class, () -> service.view("tok"));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void sourceTrendShouldMergeDomainsAndZeroFill() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        doReturn(conversation).when(conversationService).requireOwned("u1", "c1");
        doReturn(share(0, null)).when(shareMapper).selectOne(any());
        String today = java.time.LocalDate.now(ZoneOffset.UTC).toString();
        doReturn(List.of(
                        sourceDaily(today, "https://mp.weixin.qq.com/s/a", 2L),
                        sourceDaily(today, "https://mp.weixin.qq.com/s/b", 1L),
                        sourceDaily(today, "", 4L)))
                .when(viewMapper).sourceDaily(any(), any());

        ShareSourceTrendVO trend = service.sourceTrend("u1", "c1", "s1", 7);

        assertEquals(7, trend.days());
        assertEquals(2, trend.sources().size());
        assertEquals("直接访问", trend.sources().get(0).source());
        assertEquals(4, trend.sources().get(0).total());
        assertEquals(7, trend.sources().get(0).days().size());
        assertEquals("mp.weixin.qq.com", trend.sources().get(1).source());
        assertEquals(3, trend.sources().get(1).total());
        assertEquals(3, trend.sources().get(1).days().get(6).views());
    }

    @Test
    void sourceTrendShouldRejectUnknownShare() {
        doReturn(null).when(shareMapper).selectOne(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.sourceTrend("u1", "c1", "missing", 7));

        assertEquals(ErrorCode.SHARE_NOT_FOUND, ex.getErrorCode());
    }

    private ShareViewRows.SourceDaily sourceDaily(String day, String source, long views) {
        ShareViewRows.SourceDaily row = new ShareViewRows.SourceDaily();
        row.setDay(day);
        row.setSource(source);
        row.setViews(views);
        return row;
    }

    private ConversationShare share(int revoked, LocalDateTime expiresAt) {
        ConversationShare share = new ConversationShare();
        share.setId("s1");
        share.setConversationId("c1");
        share.setOwnerId("u1");
        share.setToken("tok");
        share.setTitle("标题");
        share.setRevoked(revoked);
        share.setExpiresAt(expiresAt);
        share.setViewCount(0);
        share.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        return share;
    }
}
