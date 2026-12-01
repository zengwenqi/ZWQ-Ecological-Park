package com.agenthub.knowledge.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.knowledge.dto.CreateKbRequest;
import com.agenthub.knowledge.dto.RebuildRequest;
import com.agenthub.knowledge.dto.RetrievalDebugRequest;
import com.agenthub.knowledge.dto.UpdateKbRequest;
import com.agenthub.knowledge.service.DocumentService;
import com.agenthub.knowledge.service.IngestService;
import com.agenthub.knowledge.service.KnowledgeBaseService;
import com.agenthub.knowledge.service.RetrievalDebugService;
import com.agenthub.knowledge.vo.DocumentVO;
import com.agenthub.knowledge.vo.KbVO;
import com.agenthub.knowledge.vo.RebuildVO;
import com.agenthub.knowledge.vo.RetrievalDebugVO;
import com.agenthub.knowledge.vo.UploadResultVO;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 知识库管理接口，契约见 05 §12.3 K-01~K-07、K-14~K-15。
 */
@RestController
@RequestMapping("/knowledge-bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final DocumentService documentService;
    private final IngestService ingestService;
    private final RetrievalDebugService retrievalDebugService;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService,
                                   DocumentService documentService,
                                   IngestService ingestService,
                                   RetrievalDebugService retrievalDebugService) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentService = documentService;
        this.ingestService = ingestService;
        this.retrievalDebugService = retrievalDebugService;
    }

    @GetMapping
    public Result<PageResult<KbVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                         @RequestParam(required = false) String visibility,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        return Result.ok(knowledgeBaseService.list(principal.userId(), visibility, keyword, page, size));
    }

    @PostMapping
    public ResponseEntity<Result<KbVO>> create(@AuthenticationPrincipal AuthPrincipal principal,
                                               @Valid @RequestBody CreateKbRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Result.ok(knowledgeBaseService.create(principal.userId(), request)));
    }

    @GetMapping("/{id}")
    public Result<KbVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable("id") String id) {
        return Result.ok(knowledgeBaseService.detail(principal.userId(), id));
    }

    @PatchMapping("/{id}")
    public Result<KbVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                               @PathVariable("id") String id,
                               @Valid @RequestBody UpdateKbRequest request) {
        return Result.ok(knowledgeBaseService.update(principal.userId(), principal.role(), id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        knowledgeBaseService.delete(principal.userId(), principal.role(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/documents")
    public Result<PageResult<DocumentVO>> documents(@AuthenticationPrincipal AuthPrincipal principal,
                                                    @PathVariable("id") String id,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) String keyword,
                                                    @RequestParam(defaultValue = "1") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return Result.ok(documentService.list(principal.userId(), id, status, keyword, page, size));
    }

    @PostMapping(value = "/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<UploadResultVO> upload(@AuthenticationPrincipal AuthPrincipal principal,
                                         @PathVariable("id") String id,
                                         @RequestParam("files") List<MultipartFile> files,
                                         @RequestParam(value = "ocr", defaultValue = "false") boolean ocr) {
        return Result.ok(documentService.upload(principal.userId(), principal.role(), id, files, ocr));
    }

    @PostMapping("/{id}/rebuild")
    public Result<RebuildVO> rebuild(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id,
                                     @RequestBody(required = false) RebuildRequest request) {
        var kb = knowledgeBaseService.requireWritable(principal.userId(), principal.role(), id);
        return Result.ok(ingestService.rebuild(kb, request));
    }

    @PostMapping("/{id}/retrieval-debug")
    public Result<RetrievalDebugVO> retrievalDebug(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @PathVariable("id") String id,
                                                   @RequestBody(required = false) RetrievalDebugRequest request) {
        return Result.ok(retrievalDebugService.debug(principal.userId(), principal.role(), id, request));
    }
}
