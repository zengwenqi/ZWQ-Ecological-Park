package com.agenthub.eval.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.eval.dto.CreateCasesRequest;
import com.agenthub.eval.dto.CreateDatasetRequest;
import com.agenthub.eval.dto.UpdateCaseRequest;
import com.agenthub.eval.dto.UpdateDatasetRequest;
import com.agenthub.eval.service.EvalDatasetService;
import com.agenthub.eval.vo.CaseBatchResultVO;
import com.agenthub.eval.vo.CaseVO;
import com.agenthub.eval.vo.DatasetVO;
import com.agenthub.eval.vo.ImportResultVO;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/**
 * 评测数据集与用例接口，契约见 05 §12.6。
 */
@RestController
@RequestMapping("/eval")
public class EvalDatasetController {

    private final EvalDatasetService datasetService;

    public EvalDatasetController(EvalDatasetService datasetService) {
        this.datasetService = datasetService;
    }

    @GetMapping("/datasets")
    public Result<PageResult<DatasetVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                              @RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return Result.ok(datasetService.list(principal, page, size));
    }

    @PostMapping("/datasets")
    public ResponseEntity<Result<DatasetVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @Valid @RequestBody CreateDatasetRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(datasetService.create(principal, request)));
    }

    @GetMapping("/datasets/{id}")
    public Result<DatasetVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable("id") String id) {
        return Result.ok(datasetService.detail(principal, id));
    }

    @PatchMapping("/datasets/{id}")
    public Result<DatasetVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                    @PathVariable("id") String id,
                                    @Valid @RequestBody UpdateDatasetRequest request) {
        return Result.ok(datasetService.update(principal, id, request));
    }

    @DeleteMapping("/datasets/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        datasetService.delete(principal, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/datasets/{id}/cases")
    public Result<PageResult<CaseVO>> cases(@AuthenticationPrincipal AuthPrincipal principal,
                                            @PathVariable("id") String id,
                                            @RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(datasetService.listCases(principal, id, page, size));
    }

    @PostMapping("/datasets/{id}/cases")
    public Result<CaseBatchResultVO> createCases(@AuthenticationPrincipal AuthPrincipal principal,
                                                 @PathVariable("id") String id,
                                                 @RequestBody CreateCasesRequest request) {
        return Result.ok(datasetService.createCases(principal, id, request));
    }

    @PutMapping("/cases/{id}")
    public Result<CaseVO> updateCase(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id,
                                     @RequestBody UpdateCaseRequest request) {
        return Result.ok(datasetService.updateCase(principal, id, request));
    }

    @DeleteMapping("/cases/{id}")
    public ResponseEntity<Void> deleteCase(@AuthenticationPrincipal AuthPrincipal principal,
                                           @PathVariable("id") String id) {
        datasetService.deleteCase(principal, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/datasets/{id}/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ImportResultVO> importCases(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("id") String id,
                                              @RequestParam("file") MultipartFile file) {
        return Result.ok(datasetService.importCases(principal, id, file));
    }

    @GetMapping("/datasets/{id}/export")
    public ResponseEntity<byte[]> export(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("id") String id) {
        byte[] content = datasetService.exportCases(principal, id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("cases.jsonl", StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType("application/x-ndjson;charset=UTF-8"))
                .body(content);
    }
}
