package com.agenthub.memory.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.memory.dto.UpdateMemorySettingsRequest;
import com.agenthub.memory.service.MemoryService;
import com.agenthub.memory.vo.MemoryClearVO;
import com.agenthub.memory.vo.MemoryExportVO;
import com.agenthub.memory.vo.MemorySettingsVO;
import com.agenthub.memory.vo.MemoryVO;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 长期记忆接口，契约见 05 §12.5 M-01~M-06。
 */
@RestController
public class MemoryController {

    private final MemoryService memoryService;

    public MemoryController(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @GetMapping("/memories")
    public Result<PageResult<MemoryVO>> list(@AuthenticationPrincipal AuthPrincipal principal,
                                             @RequestParam(required = false) String type,
                                             @RequestParam(required = false) String status,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String sort,
                                             @RequestParam(defaultValue = "1") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return Result.ok(memoryService.list(principal.userId(), type, status, keyword, sort, page, size));
    }

    @DeleteMapping("/memories/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthPrincipal principal,
                                       @PathVariable("id") String id) {
        memoryService.delete(principal.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/memories")
    public Result<MemoryClearVO> clear(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(memoryService.clear(principal.userId()));
    }

    @GetMapping("/memory/settings")
    public Result<MemorySettingsVO> settings(@AuthenticationPrincipal AuthPrincipal principal) {
        return Result.ok(memoryService.settings(principal.userId()));
    }

    @PutMapping("/memory/settings")
    public Result<MemorySettingsVO> updateSettings(@AuthenticationPrincipal AuthPrincipal principal,
                                                   @Valid @RequestBody UpdateMemorySettingsRequest request) {
        return Result.ok(memoryService.updateSettings(principal.userId(), request.enabled()));
    }

    @GetMapping("/memories/export")
    public ResponseEntity<MemoryExportVO> export(@AuthenticationPrincipal AuthPrincipal principal) {
        MemoryExportVO export = memoryService.export(principal.userId());
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("memories.json", StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .body(export);
    }
}
