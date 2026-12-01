package com.agenthub.knowledge.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import com.agenthub.knowledge.dto.UpdateChunkRequest;
import com.agenthub.knowledge.service.DocumentService;
import com.agenthub.knowledge.vo.ChunkDetailVO;
import com.agenthub.knowledge.vo.ChunkVO;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 切片启停接口，契约见 05 §12.3 K-13。
 */
@RestController
@RequestMapping("/chunks")
public class ChunkController {

    private final DocumentService documentService;

    public ChunkController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @GetMapping("/{chunkId}")
    public Result<ChunkDetailVO> detail(@AuthenticationPrincipal AuthPrincipal principal,
                                        @PathVariable("chunkId") String chunkId) {
        return Result.ok(documentService.chunkDetail(principal.userId(), principal.role(), chunkId));
    }

    @PatchMapping("/{chunkId}")
    public Result<ChunkVO> update(@AuthenticationPrincipal AuthPrincipal principal,
                                  @PathVariable("chunkId") String chunkId,
                                  @Valid @RequestBody UpdateChunkRequest request) {
        return Result.ok(documentService.toggleChunk(
                principal.userId(), principal.role(), chunkId, request.enabled()));
    }
}
