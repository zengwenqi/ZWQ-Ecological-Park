package com.agenthub.workspace.controller;

import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.service.ConversationService;
import com.agenthub.workspace.dto.WorkspaceToolRequest;
import com.agenthub.workspace.service.WorkspaceAgentService;
import com.agenthub.workspace.vo.WorkspaceChangeVO;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 智能面回调的内部工作空间工具接口，使用 {@code X-Internal-Token} 鉴权。
 *
 * <p>列目录、读文件、写文件与删除都立即执行；写/删同时记录净变更，
 * 用户在前端右侧看板事后保留或还原。</p>
 */
@RestController
@RequestMapping("/internal/workspace")
public class WorkspaceInternalController {

    private final WorkspaceAgentService agentService;
    private final ConversationService conversationService;
    private final AppProperties properties;

    public WorkspaceInternalController(WorkspaceAgentService agentService,
                                       ConversationService conversationService,
                                       AppProperties properties) {
        this.agentService = agentService;
        this.conversationService = conversationService;
        this.properties = properties;
    }

    @PostMapping("/tools/list")
    public Result<List<WorkspaceAgentService.Entry>> list(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody WorkspaceToolRequest request) {
        requireToken(token);
        return Result.ok(agentService.list(requireUserId(request), requireFolder(request), request.path()));
    }

    @PostMapping("/tools/read")
    public Result<WorkspaceAgentService.ReadResult> read(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody WorkspaceToolRequest request) {
        requireToken(token);
        return Result.ok(agentService.read(requireUserId(request), requireFolder(request), request.path()));
    }

    @PostMapping("/tools/write")
    public Result<WorkspaceChangeVO> write(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody WorkspaceToolRequest request) {
        requireToken(token);
        String userId = requireUserId(request);
        String folderId = requireFolder(request);
        String conversationId = requireConversation(request, userId, folderId);
        return Result.ok(agentService.write(userId, conversationId, folderId,
                request.path(), request.content()));
    }

    @PostMapping("/tools/delete")
    public Result<WorkspaceChangeVO> delete(
            @RequestHeader(value = "X-Internal-Token", required = false) String token,
            @RequestBody WorkspaceToolRequest request) {
        requireToken(token);
        String userId = requireUserId(request);
        String folderId = requireFolder(request);
        String conversationId = requireConversation(request, userId, folderId);
        return Result.ok(agentService.delete(userId, conversationId, folderId,
                request.path()));
    }

    private String requireConversation(WorkspaceToolRequest request, String userId, String folderId) {
        if (!StringUtils.hasText(request.conversationId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少会话标识");
        }
        Conversation conversation = conversationService.requireOwned(userId, request.conversationId());
        if (!folderId.equals(conversation.getWorkspaceNodeId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "工作空间目录与会话绑定不一致");
        }
        return conversation.getId();
    }

    private void requireToken(String token) {
        String expected = properties.agent() == null ? null : properties.agent().internalToken();
        if (!StringUtils.hasText(expected) || !expected.equals(token)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    private String requireUserId(WorkspaceToolRequest request) {
        if (request == null || !StringUtils.hasText(request.userId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少用户标识");
        }
        return request.userId();
    }

    private String requireFolder(WorkspaceToolRequest request) {
        if (!StringUtils.hasText(request.folderId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少工作空间目录");
        }
        return request.folderId();
    }
}
