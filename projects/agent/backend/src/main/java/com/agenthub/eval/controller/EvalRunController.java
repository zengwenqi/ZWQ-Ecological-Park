package com.agenthub.eval.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.eval.dto.CreateRunRequest;
import com.agenthub.eval.dto.EvalEstimateRequest;
import com.agenthub.eval.service.EvalRunService;
import com.agenthub.eval.vo.EvalCompareVO;
import com.agenthub.eval.vo.EvalEstimateVO;
import com.agenthub.eval.vo.EvalResultVO;
import com.agenthub.eval.vo.EvalRunVO;
import com.agenthub.eval.vo.ReportFileVO;
import com.agenthub.eval.vo.RetryRunVO;
import com.agenthub.eval.vo.RunStatusVO;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 评测运行与对比接口，契约见 05 §12.6。
 */
@RestController
@RequestMapping("/eval")
public class EvalRunController {

    private final EvalRunService runService;

    public EvalRunController(EvalRunService runService) {
        this.runService = runService;
    }

    @PostMapping("/runs")
    public ResponseEntity<Result<EvalRunVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @Valid @RequestBody CreateRunRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(runService.createRun(principal, request)));
    }

    /**
     * T-09：发起前预估调用次数与 token 消耗。
     */
    @PostMapping("/runs/estimate")
    public Result<EvalEstimateVO> estimate(@AuthenticationPrincipal AuthPrincipal principal,
                                           @RequestBody EvalEstimateRequest request) {
        return Result.ok(runService.estimate(principal, request));
    }

    @GetMapping("/runs")
    public Result<PageResult<EvalRunVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                              @RequestParam(required = false) String datasetId,
                                              @RequestParam(required = false) String status,
                                              @RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return Result.ok(runService.list(principal, datasetId, status, page, size));
    }

    @GetMapping("/runs/{id}")
    public Result<EvalRunVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable("id") String id) {
        return Result.ok(runService.detail(principal, id));
    }

    @GetMapping("/runs/{id}/results")
    public Result<PageResult<EvalResultVO>> results(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @PathVariable("id") String id,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(defaultValue = "1") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return Result.ok(runService.results(principal, id, status, page, size));
    }

    @PostMapping("/runs/{id}/cancel")
    public Result<RunStatusVO> cancel(@AuthenticationPrincipal AuthPrincipal principal,
                                      @PathVariable("id") String id) {
        return Result.ok(runService.cancel(principal, id));
    }

    @PostMapping("/runs/{id}/retry-failed")
    public Result<RetryRunVO> retryFailed(@AuthenticationPrincipal AuthPrincipal principal,
                                          @PathVariable("id") String id) {
        return Result.ok(runService.retryFailed(principal, id));
    }

    @GetMapping("/runs/{id}/report")
    public ResponseEntity<?> report(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable("id") String id,
                                    @RequestParam(defaultValue = "json") String format) {
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Result.ok(runService.reportJson(principal, id)));
        }
        ReportFileVO file = runService.reportFile(principal, id, format);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    @GetMapping("/compare")
    public Result<EvalCompareVO> compare(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam("baseRunId") String baseRunId,
                                         @RequestParam("targetRunId") String targetRunId) {
        return Result.ok(runService.compare(principal, baseRunId, targetRunId));
    }
}
