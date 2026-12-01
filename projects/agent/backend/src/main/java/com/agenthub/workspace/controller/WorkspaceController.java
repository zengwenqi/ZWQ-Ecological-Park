package com.agenthub.workspace.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.conversation.service.ConversationService;
import com.agenthub.workspace.dto.ChangeDecisionRequest;
import com.agenthub.workspace.dto.CreateFolderRequest;
import com.agenthub.workspace.dto.MoveNodeRequest;
import com.agenthub.workspace.dto.RenameNodeRequest;
import com.agenthub.workspace.entity.WorkspaceNode;
import com.agenthub.workspace.service.WorkspaceChangeService;
import com.agenthub.workspace.service.WorkspaceService;
import com.agenthub.workspace.vo.WorkspaceChangeDetailVO;
import com.agenthub.workspace.vo.WorkspaceChangeVO;
import com.agenthub.workspace.vo.WorkspaceFileTextVO;
import com.agenthub.workspace.vo.WorkspaceNodeVO;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 用户文件工作空间：浏览、建目录、上传、改名、删除与下载/预览。
 *
 * <p>智能体写/删立即执行，右侧看板通过 {@code /workspace/changes} 拉取待确认变更，
 * 用户可保留或按基线快照还原。</p>
 */
@RestController
@RequestMapping("/workspace")
public class WorkspaceController {

    private final WorkspaceService workspaceService;
    private final WorkspaceChangeService changeService;
    private final ConversationService conversationService;

    public WorkspaceController(WorkspaceService workspaceService,
                               WorkspaceChangeService changeService,
                               ConversationService conversationService) {
        this.workspaceService = workspaceService;
        this.changeService = changeService;
        this.conversationService = conversationService;
    }

    @GetMapping("/nodes")
    public Result<List<WorkspaceNodeVO>> children(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @RequestParam(value = "parentId", required = false) String parentId) {
        return Result.ok(workspaceService.children(principal.userId(), parentId));
    }

    @GetMapping("/tree")
    public Result<List<WorkspaceNodeVO>> tree(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(workspaceService.tree(principal.userId()));
    }

    @PostMapping("/folders")
    public Result<WorkspaceNodeVO> createFolder(@AuthenticationPrincipal AuthPrincipal principal,
                                                @RequestBody CreateFolderRequest request) {
        return Result.ok(workspaceService.createFolder(principal.userId(), request.parentId(), request.name()));
    }

    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<WorkspaceNodeVO> upload(@AuthenticationPrincipal AuthPrincipal principal,
                                          @RequestParam(value = "parentId", required = false) String parentId,
                                          @RequestPart("file") MultipartFile file) {
        return Result.ok(workspaceService.upload(principal.userId(), parentId, file));
    }

    @PatchMapping("/nodes/{id}")
    public Result<WorkspaceNodeVO> rename(@AuthenticationPrincipal AuthPrincipal principal,
                                          @PathVariable("id") String id,
                                          @RequestBody RenameNodeRequest request) {
        return Result.ok(workspaceService.rename(principal.userId(), id, request.name()));
    }

    @PatchMapping("/nodes/{id}/move")
    public Result<WorkspaceNodeVO> move(@AuthenticationPrincipal AuthPrincipal principal,
                                        @PathVariable("id") String id,
                                        @RequestBody MoveNodeRequest request) {
        return Result.ok(workspaceService.move(principal.userId(), id, request.parentId()));
    }

    @DeleteMapping("/nodes/{id}")
    public Result<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable("id") String id) {
        workspaceService.delete(principal.userId(), id);
        return Result.ok();
    }

    @GetMapping("/files/{id}/download")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @PathVariable("id") String id) {
        return stream(principal.userId(), id, ContentDisposition.attachment());
    }

    /** 把目录连同全部下级文件打包为 ZIP 下载，用于导出整个项目 */
    @GetMapping("/nodes/{id}/archive")
    public ResponseEntity<StreamingResponseBody> archive(@AuthenticationPrincipal AuthPrincipal principal,
                                                         @PathVariable("id") String id) {
        WorkspaceNode node = workspaceService.requireFolder(principal.userId(), id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(node.getName() + ".zip", StandardCharsets.UTF_8)
                .build();
        StreamingResponseBody body =
                outputStream -> workspaceService.writeArchive(principal.userId(), id, outputStream);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(body);
    }

    @GetMapping("/files/{id}/preview")
    public ResponseEntity<InputStreamResource> preview(@AuthenticationPrincipal AuthPrincipal principal,
                                                       @PathVariable("id") String id) {
        return stream(principal.userId(), id, ContentDisposition.inline());
    }

    /** 文本内容（≤2MB），供右侧看板预览与语法高亮 */
    @GetMapping("/files/{id}/content")
    public Result<WorkspaceFileTextVO> fileContent(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @PathVariable("id") String id) {
        return Result.ok(changeService.fileText(principal.userId(), id));
    }

    /** 会话待确认的智能体文件变更 */
    @GetMapping("/changes")
    public Result<List<WorkspaceChangeVO>> changes(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @RequestParam("conversationId") String conversationId) {
        if (!StringUtils.hasText(conversationId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少会话标识");
        }
        conversationService.requireOwned(principal.userId(), conversationId);
        return Result.ok(changeService.listPending(principal.userId(), conversationId));
    }

    /** 变更详情，含结构化行级 diff */
    @GetMapping("/changes/{id}")
    public Result<WorkspaceChangeDetailVO> changeDetail(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @PathVariable("id") String id) {
        return Result.ok(changeService.detail(principal.userId(), id));
    }

    /** 审阅决策：approve 保留改动，revert 按基线快照还原 */
    @PostMapping("/changes/{id}/decision")
    public Result<WorkspaceChangeVO> decideChange(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable("id") String id,
                                                  @RequestBody ChangeDecisionRequest request) {
        String action = request == null ? null : request.action();
        if ("approve".equals(action)) {
            return Result.ok(changeService.approve(principal.userId(), id));
        }
        if ("revert".equals(action)) {
            return Result.ok(changeService.revert(principal.userId(), id));
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "action 只支持 approve 或 revert");
    }

    private ResponseEntity<InputStreamResource> stream(String userId, String id, ContentDisposition.Builder kind) {
        WorkspaceNode node = workspaceService.requireFile(userId, id);
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            mediaType = MediaType.parseMediaType(node.getMimeType());
        } catch (RuntimeException ignored) {
            // MIME 异常时退回二进制流，不阻断下载
        }
        ContentDisposition disposition = kind
                .filename(node.getName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=60")
                .contentType(mediaType)
                .body(new InputStreamResource(workspaceService.openStream(node)));
    }
}
