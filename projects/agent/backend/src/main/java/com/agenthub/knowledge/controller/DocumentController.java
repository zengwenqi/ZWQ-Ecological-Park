package com.agenthub.knowledge.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.knowledge.service.DocumentService;
import com.agenthub.knowledge.vo.ChunkVO;
import com.agenthub.knowledge.vo.DocumentVO;
import com.agenthub.knowledge.vo.RetryVO;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 文档接口，契约见 05 §12.3 K-08~K-12。
 */
@RestController
@RequestMapping("/documents")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @GetMapping("/{id}")
    public Result<DocumentVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                     @PathVariable("id") String id) {
        return Result.ok(documentService.detail(principal.userId(), principal.role(), id));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal AuthPrincipal principal,
                                                        @PathVariable("id") String id) {
        DocumentService.DownloadFile file = documentService.download(principal.userId(), principal.role(), id);
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(file.mime());
        } catch (RuntimeException ex) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.name(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(mediaType)
                .contentLength(file.size())
                .body(new InputStreamResource(file.stream()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        documentService.delete(principal.userId(), principal.role(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/retry")
    public Result<RetryVO> retry(@AuthenticationPrincipal AuthPrincipal principal,
                                 @PathVariable("id") String id,
                                 @RequestParam(value = "ocr", defaultValue = "false") boolean ocr) {
        return Result.ok(documentService.retry(principal.userId(), principal.role(), id, ocr));
    }

    @GetMapping("/{id}/chunks")
    public Result<PageResult<ChunkVO>> chunks(@AuthenticationPrincipal AuthPrincipal principal,
                                              @PathVariable("id") String id,
                                              @RequestParam(required = false) Integer level,
                                              @RequestParam(required = false) Boolean enabled,
                                              @RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "50") int size) {
        return Result.ok(documentService.chunks(
                principal.userId(), principal.role(), id, level, enabled, page, size));
    }
}
