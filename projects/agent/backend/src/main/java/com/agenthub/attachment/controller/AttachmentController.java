package com.agenthub.attachment.controller;

import com.agenthub.attachment.service.AttachmentService;
import com.agenthub.attachment.vo.AttachmentVO;
import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.Result;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 对话附件上传，契约见 05 §12.2 C-13。
 */
@RestController
@RequestMapping("/attachments")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<AttachmentVO> upload(@AuthenticationPrincipal AuthPrincipal principal,
                                       @RequestPart("file") MultipartFile file) {
        return Result.ok(attachmentService.upload(principal.userId(), file));
    }
}
