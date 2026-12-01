package com.agenthub.conversation.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.conversation.dto.UpdateConversationRequest;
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
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * T-03：会话默认路由模式更新校验。
 */
class ConversationUpdateModeTest {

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

    private Conversation ownedConversation() {
        Conversation conversation = new Conversation();
        conversation.setId("c1");
        conversation.setUserId("u1");
        conversation.setTitle("会话");
        conversation.setDefaultMode("auto");
        return conversation;
    }

    @Test
    void updateShouldPersistDefaultMode() {
        doReturn(ownedConversation()).when(conversationMapper).selectOne(any());
        doReturn(1).when(conversationMapper).updateById(any(Conversation.class));

        service.update("u1", "c1", new UpdateConversationRequest(null, null, null, null, "deep", null, null));

        ArgumentCaptor<Conversation> captor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationMapper).updateById(captor.capture());
        assertEquals("deep", captor.getValue().getDefaultMode());
        assertNotNull(captor.getValue().getUpdatedAt());
    }

    @Test
    void invalidModeShouldFail() {
        doReturn(ownedConversation()).when(conversationMapper).selectOne(any());

        assertThrows(BusinessException.class, () -> service.update("u1", "c1",
                new UpdateConversationRequest(null, null, null, null, "turbo", null, null)));
    }
}
