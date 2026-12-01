package com.agenthub.usage.mapper;

import java.math.BigDecimal;

/**
 * 用量聚合查询的行模型，仅供 {@link UsageDailyMapper} 映射使用。
 */
public final class UsageRows {

    private UsageRows() {
    }

    /** 明细聚合行：按用户、路由、模型分组。 */
    public static class Aggregate {

        private String userId;
        private String route;
        private String model;
        private Integer requestCount;
        private Integer successCount;
        private Long inputTokens;
        private Long outputTokens;

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public String getRoute() {
            return route;
        }

        public void setRoute(String route) {
            this.route = route;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Integer getRequestCount() {
            return requestCount;
        }

        public void setRequestCount(Integer requestCount) {
            this.requestCount = requestCount;
        }

        public Integer getSuccessCount() {
            return successCount;
        }

        public void setSuccessCount(Integer successCount) {
            this.successCount = successCount;
        }

        public Long getInputTokens() {
            return inputTokens;
        }

        public void setInputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
        }

        public Long getOutputTokens() {
            return outputTokens;
        }

        public void setOutputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
        }
    }

    /** 汇总行：区间内按用户（或全量）累加。 */
    public static class Total {

        private Long requestCount;
        private Long successCount;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costAmount;

        public Long getRequestCount() {
            return requestCount;
        }

        public void setRequestCount(Long requestCount) {
            this.requestCount = requestCount;
        }

        public Long getSuccessCount() {
            return successCount;
        }

        public void setSuccessCount(Long successCount) {
            this.successCount = successCount;
        }

        public Long getInputTokens() {
            return inputTokens;
        }

        public void setInputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
        }

        public Long getOutputTokens() {
            return outputTokens;
        }

        public void setOutputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
        }

        public BigDecimal getCostAmount() {
            return costAmount;
        }

        public void setCostAmount(BigDecimal costAmount) {
            this.costAmount = costAmount;
        }
    }

    /** 成本趋势行：统计日 + 模型。 */
    public static class DateCost {

        private String statDate;
        private String model;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costAmount;

        public String getStatDate() {
            return statDate;
        }

        public void setStatDate(String statDate) {
            this.statDate = statDate;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Long getInputTokens() {
            return inputTokens;
        }

        public void setInputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
        }

        public Long getOutputTokens() {
            return outputTokens;
        }

        public void setOutputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
        }

        public BigDecimal getCostAmount() {
            return costAmount;
        }

        public void setCostAmount(BigDecimal costAmount) {
            this.costAmount = costAmount;
        }
    }
}
