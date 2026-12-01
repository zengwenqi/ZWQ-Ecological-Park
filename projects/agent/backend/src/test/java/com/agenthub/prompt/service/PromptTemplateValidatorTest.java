package com.agenthub.prompt.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Prompt 模板校验与摘要，覆盖变量双向比对与占位符语法。
 */
class PromptTemplateValidatorTest {

    @Test
    void acceptsMatchingVariables() {
        Map<String, Object> variables = variables("question", "context_block");

        PromptTemplateValidator.validate("你是 AgentHub，请回答 {{question}}，参考 {{ context_block }}。", variables);

        assertThat(PromptTemplateValidator.placeholders("{{a}} 与 {{ b }}"))
                .containsExactly("a", "b");
        assertThat(PromptTemplateValidator.placeholders("没有占位符")).isEmpty();
    }

    @Test
    void rejectsPlaceholderMissingFromVariables() {
        assertThatThrownBy(() -> PromptTemplateValidator.validate(
                "请回答 {{question}}，参考 {{context_block}}。", variables("question")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PROMPT_TEMPLATE_INVALID));
    }

    @Test
    void rejectsDeclaredVariableMissingFromContent() {
        assertThatThrownBy(() -> PromptTemplateValidator.validate(
                "请回答 {{question}}。", variables("question", "context_block")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PROMPT_TEMPLATE_INVALID));
    }

    @Test
    void rejectsUnpairedBraces() {
        assertThatThrownBy(() -> PromptTemplateValidator.validate("请回答 {{question}。", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PromptTemplateValidator.validate("请回答 question}}。", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PromptTemplateValidator.validate("请回答 {{ }}。", null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsBlankContent() {
        assertThatThrownBy(() -> PromptTemplateValidator.validate("   ", Map.of()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.PROMPT_TEMPLATE_INVALID));
        assertThatThrownBy(() -> PromptTemplateValidator.validate(null, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void hashIsSixteenLowercaseHexChars() {
        String hash = PromptTemplateValidator.hash("你是 AgentHub");

        assertThat(hash).hasSize(16).matches("[0-9a-f]{16}");
        assertThat(PromptTemplateValidator.hash("你是 AgentHub")).isEqualTo(hash);
        assertThat(PromptTemplateValidator.hash("你是 AgentHub。")).isNotEqualTo(hash);
    }

    private static Map<String, Object> variables(String... names) {
        Map<String, Object> variables = new LinkedHashMap<>();
        for (String name : names) {
            variables.put(name, Map.of("type", "string", "required", true));
        }
        return variables;
    }
}
