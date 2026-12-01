package com.agenthub.export;

import com.agenthub.auth.security.AuthPrincipal;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 导出中心接口，契约见 05 §12.14。
 */
@RestController
@RequestMapping("/exports")
public class ExportController {

    private final ExportService exportService;

    public ExportController(ExportService exportService) {
        this.exportService = exportService;
    }

    @GetMapping("/conversations")
    public ResponseEntity<byte[]> conversations(@AuthenticationPrincipal AuthPrincipal principal,
                                                @RequestParam(required = false) Long from,
                                                @RequestParam(required = false) Long to,
                                                @RequestParam(defaultValue = "csv") String format) {
        return download(exportService.conversations(principal.userId(), from, to, format));
    }

    @GetMapping("/messages")
    public ResponseEntity<byte[]> messages(@AuthenticationPrincipal AuthPrincipal principal,
                                           @RequestParam(required = false) Long from,
                                           @RequestParam(required = false) Long to,
                                           @RequestParam(defaultValue = "csv") String format) {
        return download(exportService.messages(principal.userId(), from, to, format));
    }

    @GetMapping("/usage")
    public ResponseEntity<byte[]> usage(@AuthenticationPrincipal AuthPrincipal principal,
                                        @RequestParam(required = false) Long from,
                                        @RequestParam(required = false) Long to,
                                        @RequestParam(defaultValue = "csv") String format) {
        return download(exportService.usage(principal.userId(), from, to, format));
    }

    private ResponseEntity<byte[]> download(ExportService.ExportFile file) {
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
