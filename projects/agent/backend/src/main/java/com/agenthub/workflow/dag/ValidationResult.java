package com.agenthub.workflow.dag;

import java.util.List;

/**
 * DAG 校验响应，见 05 §12.7 的 validate 接口。
 */
public record ValidationResult(boolean valid, List<ValidationError> errors) {

    public static ValidationResult ok() {
        return new ValidationResult(true, List.of());
    }

    public static ValidationResult fail(List<ValidationError> errors) {
        return new ValidationResult(false, errors);
    }

    public String summary() {
        return errors.isEmpty() ? "" : errors.get(0).message();
    }
}
