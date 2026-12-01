package com.agenthub.tool.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpPolicyTest {

    @Test
    void acceptsSlugInLowercaseWithDigitsAndUnderscore() {
        assertThat(McpPolicy.isValidSlug("weather")).isTrue();
        assertThat(McpPolicy.isValidSlug("web_search2")).isTrue();
        assertThat(McpPolicy.isValidSlug("Weather")).isFalse();
        assertThat(McpPolicy.isValidSlug("w")).isFalse();
        assertThat(McpPolicy.isValidSlug("1weather")).isFalse();
    }

    @Test
    void acceptsHttpAndHttpsUrl() {
        assertThat(McpPolicy.isSafeUrl("http://127.0.0.1:18080/mcp")).isTrue();
        assertThat(McpPolicy.isSafeUrl("https://example.com/mcp")).isTrue();
    }

    @Test
    void rejectsUnsafeSchemeAndMetadataHosts() {
        assertThat(McpPolicy.isSafeUrl("ftp://example.com/mcp")).isFalse();
        assertThat(McpPolicy.isSafeUrl("file:///etc/passwd")).isFalse();
        assertThat(McpPolicy.isSafeUrl("http://169.254.169.254/latest/meta-data")).isFalse();
        assertThat(McpPolicy.isSafeUrl("http://metadata.google.internal/")).isFalse();
        assertThat(McpPolicy.isSafeUrl("not a url")).isFalse();
    }

    @Test
    void stdioRequiresCommand() {
        assertThatThrownBy(() -> McpPolicy.validateConfig("stdio", " ", null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.MCP_CONFIG_INVALID));
        McpPolicy.validateConfig("stdio", "python", null);
    }

    @Test
    void httpRequiresSafeUrl() {
        assertThatThrownBy(() -> McpPolicy.validateConfig("http", null, "http://169.254.169.254/"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.TOOL_URL_UNSAFE));
        assertThatThrownBy(() -> McpPolicy.validateConfig("http", null, " "))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.MCP_CONFIG_INVALID));
    }

    @Test
    void rejectsUnknownTransport() {
        assertThatThrownBy(() -> McpPolicy.validateConfig("grpc", null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.MCP_CONFIG_INVALID));
    }
}
