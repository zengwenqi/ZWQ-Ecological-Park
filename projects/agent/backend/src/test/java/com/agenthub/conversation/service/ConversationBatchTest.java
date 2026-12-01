package com.agenthub.conversation.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.conversation.dto.BatchConversationRequest;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.entity.Message;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.conversation.mapper.MessageMapper;
import com.agenthub.model.service.ModelConfigService;
import com.agenthub.user.service.UserService;
import com.agenthub.workspace.service.WorkspaceService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

/**
 * 会话批量操作校验用例。
 */
class ConversationBatchTest {

    private final ConversationMapper conversationMapper = mock(ConversationMapper.class);
    private final MessageMapper messageMapper = mock(MessageMapper.class);
    private final UserService userService = mock(UserService.class);
    private final ModelConfigService modelConfigService = mock(ModelConfigService.class);
    private final WorkspaceService workspaceService = mock(WorkspaceService.class);
    private final ConversationService service =
            new ConversationService(conversationMapper, messageMapper, userService, modelConfigService,
                    workspaceService);

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Conversation.class);
        TableInfoHelper.initTableInfo(assistant, Message.class);
    }

    @Test
    void archiveShouldReturnAffectedRows() {
        doReturn(2).when(conversationMapper).update(any(), any());

        int affected = service.batch("u1", new BatchConversationRequest("archive", List.of("c1", "c2"), null));

        assertEquals(2, affected);
    }

    @Test
    void unsupportedActionShouldFail() {
        assertThrows(BusinessException.class,
                () -> service.batch("u1", new BatchConversationRequest("pin", List.of("c1"), null)));
    }

    @Test
    void tagShouldRejectTooManyOrTooLongTags() {
        assertThrows(BusinessException.class, () -> service.batch("u1",
                new BatchConversationRequest("tag", List.of("c1"),
                        List.of("a", "b", "c", "d", "e", "f"))));
        assertThrows(BusinessException.class, () -> service.batch("u1",
                new BatchConversationRequest("tag", List.of("c1"), List.of("x".repeat(13)))));
    }

    @Test
    void emptyIdsShouldFail() {
        assertThrows(BusinessException.class,
                () -> service.batch("u1", new BatchConversationRequest("archive", List.of(" "), null)));
    }
}
