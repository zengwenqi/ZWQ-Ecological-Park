package com.agenthub.attachment.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentPolicyTest {

    private static final List<String> ALLOWED = List.of("pdf", "docx", "md", "txt");

    @Test
    void resolvesLowerCaseExtension() {
        assertThat(AttachmentPolicy.extensionOf("合同.PDF")).isEqualTo("pdf");
        assertThat(AttachmentPolicy.requireExtension("notes.md", ALLOWED)).isEqualTo("md");
    }

    @Test
    void rejectsUnsupportedExtension() {
        assertThatThrownBy(() -> AttachmentPolicy.requireExtension("payload.exe", ALLOWED))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
    }

    @Test
    void rejectsEmptyAndOversizeFile() {
        assertThatThrownBy(() -> AttachmentPolicy.requireSize(0, 50))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> AttachmentPolicy.requireSize(51L * 1024 * 1024, 50))
                .isInstanceOf(BusinessException.class);
        AttachmentPolicy.requireSize(1024, 50);
    }

    @Test
    void rejectsTooManyAttachments() {
        assertThatThrownBy(() -> AttachmentPolicy.requireCount(6))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.ATTACHMENT_LIMIT);
        AttachmentPolicy.requireCount(5);
    }
}
