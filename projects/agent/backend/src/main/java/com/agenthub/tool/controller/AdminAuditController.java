package com.agenthub.tool.controller;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.api.Result;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.tool.vo.AuditLogVO;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 管理端审计日志查询与导出，契约见 05 §12.9 AD-03。
 */
@RestController
@RequestMapping("/admin/audit-logs")
public class AdminAuditController {

    private final AuditLogService auditLogService;

    public AdminAuditController(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal AuthPrincipal principal,
                                  @RequestParam(required = false) String userId,
                                  @RequestParam(required = false) String action,
                                  @RequestParam(required = false) String result,
                                  @RequestParam(required = false) String category,
                                  @RequestParam(required = false) Long from,
                                  @RequestParam(required = false) Long to,
                                  @RequestParam(defaultValue = "1") int page,
                                  @RequestParam(defaultValue = "20") int size,
                                  @RequestParam(required = false) String format) {
        if (StringUtils.hasText(format)) {
            AuditLogService.ExportFile file = auditLogService.export(userId, action, result, category, from, to, format);
            ContentDisposition disposition = ContentDisposition.attachment()
                    .filename(file.filename(), StandardCharsets.UTF_8)
                    .build();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                    .contentType(MediaType.parseMediaType(file.contentType()))
                    .body(file.content());
        }
        Result<PageResult<AuditLogVO>> body = Result.ok(
                auditLogService.list(userId, action, result, category, from, to, page, size));
        return ResponseEntity.ok(body);
    }
}
