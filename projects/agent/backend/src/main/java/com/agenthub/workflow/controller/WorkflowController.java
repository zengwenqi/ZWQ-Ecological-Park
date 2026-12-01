package com.agenthub.workflow.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.workflow.dag.ValidationResult;
import com.agenthub.workflow.dto.CreateWorkflowRequest;
import com.agenthub.workflow.dto.RunWorkflowRequest;
import com.agenthub.workflow.dto.UpdateWorkflowRequest;
import com.agenthub.workflow.dto.ValidateWorkflowRequest;
import com.agenthub.workflow.service.WorkflowExecutionService;
import com.agenthub.workflow.service.WorkflowService;
import com.agenthub.workflow.vo.WorkflowRunVO;
import com.agenthub.workflow.vo.WorkflowVO;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 工作流定义与运行接口，契约见 05 §12.7 W-01~W-09。
 *
 * <p>W-08 返回 {@link SseEmitter}，运行前的校验失败仍走全局异常处理返回普通 JSON。</p>
 */
@RestController
@RequestMapping("/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;
    private final WorkflowExecutionService executionService;

    public WorkflowController(WorkflowService workflowService,
                              WorkflowExecutionService executionService) {
        this.workflowService = workflowService;
        this.executionService = executionService;
    }

    @GetMapping
    public Result<PageResult<WorkflowVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                               @RequestParam(defaultValue = "1") int page,
                                               @RequestParam(defaultValue = "20") int size,
                                               @RequestParam(required = false) String name) {
        return Result.ok(workflowService.list(principal, page, size, name));
    }

    @PostMapping
    public ResponseEntity<Result<WorkflowVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                     @Valid @RequestBody CreateWorkflowRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(workflowService.create(principal, request)));
    }

    @GetMapping("/{id}")
    public Result<WorkflowVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id) {
        return Result.ok(workflowService.detail(principal, id));
    }

    @PutMapping("/{id}")
    public Result<WorkflowVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id,
                                     @Valid @RequestBody UpdateWorkflowRequest request) {
        return Result.ok(workflowService.update(principal, id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        workflowService.delete(principal, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/copy")
    public ResponseEntity<Result<WorkflowVO>> copy(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @PathVariable("id") String id) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(workflowService.copy(principal, id)));
    }

    @PostMapping("/{id}/validate")
    public Result<ValidationResult> validate(@AuthenticationPrincipal AuthPrincipal principal,
                                             @PathVariable("id") String id,
                                             @RequestBody(required = false) ValidateWorkflowRequest request) {
        return Result.ok(workflowService.validate(principal, id, request));
    }

    /** 发布：要求已保存的 DAG 校验通过，发布后状态为 published */
    @PostMapping("/{id}/publish")
    public Result<WorkflowVO> publish(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id) {
        return Result.ok(workflowService.publish(principal, id));
    }

    /** 下线：回到草稿态，保留版本与运行记录 */
    @PostMapping("/{id}/unpublish")
    public Result<WorkflowVO> unpublish(@AuthenticationPrincipal AuthPrincipal principal,
                                        @PathVariable("id") String id) {
        return Result.ok(workflowService.unpublish(principal, id));
    }

    /** 对话页可执行的工作流：仅本人已发布，草稿不在其中 */
    @GetMapping("/published")
    public Result<List<WorkflowVO>> published(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(workflowService.listPublished(principal));
    }

    @PostMapping("/{id}/run/stream")
    public SseEmitter run(@AuthenticationPrincipal AuthPrincipal principal,
                          @PathVariable("id") String id,
                          @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                          @RequestBody(required = false) RunWorkflowRequest request) {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return executionService.run(principal, id, request, requestId, traceId);
    }

    /**
     * 对话内执行：只允许已发布工作流，草稿态返回 70014。
     * 事件序列与试运行一致，前端可直接复用流式渲染。
     */
    @PostMapping("/{id}/invoke/stream")
    public SseEmitter invoke(@AuthenticationPrincipal AuthPrincipal principal,
                             @PathVariable("id") String id,
                             @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                             @RequestBody(required = false) RunWorkflowRequest request) {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return executionService.runPublished(principal, id, request, requestId, traceId);
    }

    @GetMapping("/{id}/runs")
    public Result<PageResult<WorkflowRunVO>> runs(@AuthenticationPrincipal AuthPrincipal principal,
                                                  @PathVariable("id") String id,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "20") int size) {
        return Result.ok(workflowService.listRuns(principal, id, page, size));
    }
}
