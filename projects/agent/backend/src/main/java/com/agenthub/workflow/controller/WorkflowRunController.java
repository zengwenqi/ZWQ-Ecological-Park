package com.agenthub.workflow.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.workflow.dto.RerunWorkflowRequest;
import com.agenthub.workflow.service.WorkflowExecutionService;
import com.agenthub.workflow.service.WorkflowService;
import com.agenthub.workflow.vo.NodeRunVO;
import com.agenthub.workflow.vo.WorkflowRunVO;
import org.slf4j.MDC;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 工作流运行记录接口，契约见 05 §12.7 W-10~W-12。
 */
@RestController
@RequestMapping("/workflow-runs")
public class WorkflowRunController {

    private final WorkflowService workflowService;
    private final WorkflowExecutionService executionService;

    public WorkflowRunController(WorkflowService workflowService,
                                 WorkflowExecutionService executionService) {
        this.workflowService = workflowService;
        this.executionService = executionService;
    }

    @GetMapping("/{runId}")
    public Result<WorkflowRunVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                        @PathVariable("runId") String runId) {
        return Result.ok(workflowService.runDetail(principal, runId));
    }

    @GetMapping("/{runId}/nodes")
    public Result<List<NodeRunVO>> nodes(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("runId") String runId) {
        return Result.ok(workflowService.nodeRuns(principal, runId));
    }

    @PostMapping("/{runId}/rerun")
    public SseEmitter rerun(@AuthenticationPrincipal AuthPrincipal principal,
                            @PathVariable("runId") String runId,
                            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                            @RequestBody(required = false) RerunWorkflowRequest request) {
        String traceId = MDC.get(Result.TRACE_ID_MDC_KEY);
        return executionService.rerun(principal, runId, request, requestId, traceId);
    }
}
