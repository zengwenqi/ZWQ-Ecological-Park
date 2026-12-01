package com.agenthub.eval.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 评测结果 {@code eval_result}，DDL 见 05 §4.6。
 *
 * <p>每个运行内按用例唯一，指标为 0~1 的小数。</p>
 */
@TableName(value = "eval_result", autoResultMap = true)
public class EvalResult {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_SUCCESS = "success";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_JUDGE_FAILED = "judge_failed";
    public static final String STATUS_SKIPPED = "skipped";

    @TableId(type = IdType.INPUT)
    private String id;

    private String runId;

    private String caseId;

    private String status;

    /**
     * 检索命中明细。智能面写入切片对象数组（含 kbId/rank/score 等），
     * Mock 模式写入切片 ID 字符串数组，故元素类型为 Object。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Object> retrievedJson;

    private String answer;

    /** 回答中解析出的 [n] 引用，元素为 {index, chunkId} 对象。 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Object> citationsJson;

    private BigDecimal recall;

    private BigDecimal mrr;

    private BigDecimal faithfulness;

    private BigDecimal relevancy;

    private BigDecimal contextPrecision;

    private Integer latencyMs;

    private Integer firstTokenMs;

    private Integer tokensIn;

    private Integer tokensOut;

    private Boolean judgeFailed;

    private String errorCode;

    private LocalDateTime createdAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public String getCaseId() {
        return caseId;
    }

    public void setCaseId(String caseId) {
        this.caseId = caseId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public List<Object> getRetrievedJson() {
        return retrievedJson;
    }

    public void setRetrievedJson(List<Object> retrievedJson) {
        this.retrievedJson = retrievedJson;
    }

    public String getAnswer() {
        return answer;
    }

    public void setAnswer(String answer) {
        this.answer = answer;
    }

    public List<Object> getCitationsJson() {
        return citationsJson;
    }

    public void setCitationsJson(List<Object> citationsJson) {
        this.citationsJson = citationsJson;
    }

    public BigDecimal getRecall() {
        return recall;
    }

    public void setRecall(BigDecimal recall) {
        this.recall = recall;
    }

    public BigDecimal getMrr() {
        return mrr;
    }

    public void setMrr(BigDecimal mrr) {
        this.mrr = mrr;
    }

    public BigDecimal getFaithfulness() {
        return faithfulness;
    }

    public void setFaithfulness(BigDecimal faithfulness) {
        this.faithfulness = faithfulness;
    }

    public BigDecimal getRelevancy() {
        return relevancy;
    }

    public void setRelevancy(BigDecimal relevancy) {
        this.relevancy = relevancy;
    }

    public BigDecimal getContextPrecision() {
        return contextPrecision;
    }

    public void setContextPrecision(BigDecimal contextPrecision) {
        this.contextPrecision = contextPrecision;
    }

    public Integer getLatencyMs() {
        return latencyMs;
    }

    public void setLatencyMs(Integer latencyMs) {
        this.latencyMs = latencyMs;
    }

    public Integer getFirstTokenMs() {
        return firstTokenMs;
    }

    public void setFirstTokenMs(Integer firstTokenMs) {
        this.firstTokenMs = firstTokenMs;
    }

    public Integer getTokensIn() {
        return tokensIn;
    }

    public void setTokensIn(Integer tokensIn) {
        this.tokensIn = tokensIn;
    }

    public Integer getTokensOut() {
        return tokensOut;
    }

    public void setTokensOut(Integer tokensOut) {
        this.tokensOut = tokensOut;
    }

    public Boolean getJudgeFailed() {
        return judgeFailed;
    }

    public void setJudgeFailed(Boolean judgeFailed) {
        this.judgeFailed = judgeFailed;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
