package com.agenthub.prompt.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.config.AppProperties;
import com.agenthub.prompt.agent.HttpPromptAgentClient;
import com.agenthub.prompt.entity.PromptVersion;
import com.agenthub.prompt.mapper.PromptDefinitionMapper;
import com.agenthub.prompt.mapper.PromptVersionMapper;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.tool.service.ToolAccessService;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 发布/回滚后的 I-23 缓存失效触发规则。
 */
class PromptServiceTest {

    private final PromptVersionMapper mapper = mock(PromptVersionMapper.class);
    private final PromptDefinitionMapper definitionMapper = mock(PromptDefinitionMapper.class);
    private final ToolAccessService accessService = mock(ToolAccessService.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);
    private final HttpPromptAgentClient promptAgentClient = mock(HttpPromptAgentClient.class);
    private final AppProperties.Agent agent = mock(AppProperties.Agent.class);
    private final AppProperties properties = mock(AppProperties.class);

    private final AuthPrincipal principal =
            new AuthPrincipal("user-1", "admin", "admin", "jti-1", Instant.now(), "session-1", "web");

    private PromptService service;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new Configuration(), "");
        TableInfoHelper.initTableInfo(assistant, PromptVersion.class);
        when(properties.agent()).thenReturn(agent);
        when(agent.mockEnabled()).thenReturn(false);
        service = new PromptService(mapper, definitionMapper, accessService, auditLogService, properties, promptAgentClient);
    }

    @Test
    void publish_invalidates_prompt_cache_after_success() {
        when(mapper.selectOne(any())).thenReturn(version(2, PromptVersion.STATUS_DRAFT));

        service.publish(principal, "chat.system", 2);

        verify(promptAgentClient).invalidate(List.of("chat.system"));
    }

    @Test
    void rollback_invalidates_prompt_cache_after_success() {
        when(mapper.selectOne(any())).thenReturn(version(1, PromptVersion.STATUS_ARCHIVED));

        service.rollback(principal, "chat.system", 1);

        verify(promptAgentClient).invalidate(List.of("chat.system"));
    }

    @Test
    void mock_mode_skips_invalidation() {
        when(agent.mockEnabled()).thenReturn(true);
        when(mapper.selectOne(any())).thenReturn(version(2, PromptVersion.STATUS_DRAFT));

        service.publish(principal, "chat.system", 2);

        verify(promptAgentClient, never()).invalidate(any());
    }

    private static PromptVersion version(int number, String status) {
        PromptVersion version = new PromptVersion();
        version.setId("pv-" + number);
        version.setPromptKey("chat.system");
        version.setVersion(number);
        version.setContent("系统模板 " + number);
        version.setHash("hash-" + number);
        version.setStatus(status);
        return version;
    }
}
