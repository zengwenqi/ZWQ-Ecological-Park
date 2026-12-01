package com.agenthub.eval.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评测用例 {@code eval_case}，DDL 见 05 §4.6。
 *
 * <p>{@code case_key} 在数据集内唯一；JSON 字段统一以 {@code Json} 后缀命名。</p>
 */
@TableName(value = "eval_case", autoResultMap = true)
public class EvalCase {

    public static final String DIFFICULTY_EASY = "easy";
    public static final String DIFFICULTY_MEDIUM = "medium";
    public static final String DIFFICULTY_HARD = "hard";

    @TableId(type = IdType.INPUT)
    private String id;

    private String datasetId;

    private String caseKey;

    private String question;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> kbIdsJson;

    private String groundTruth;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> relevantChunkIdsJson;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> tagsJson;

    private String difficulty;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getDatasetId() {
        return datasetId;
    }

    public void setDatasetId(String datasetId) {
        this.datasetId = datasetId;
    }

    public String getCaseKey() {
        return caseKey;
    }

    public void setCaseKey(String caseKey) {
        this.caseKey = caseKey;
    }

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public List<String> getKbIdsJson() {
        return kbIdsJson;
    }

    public void setKbIdsJson(List<String> kbIdsJson) {
        this.kbIdsJson = kbIdsJson;
    }

    public String getGroundTruth() {
        return groundTruth;
    }

    public void setGroundTruth(String groundTruth) {
        this.groundTruth = groundTruth;
    }

    public List<String> getRelevantChunkIdsJson() {
        return relevantChunkIdsJson;
    }

    public void setRelevantChunkIdsJson(List<String> relevantChunkIdsJson) {
        this.relevantChunkIdsJson = relevantChunkIdsJson;
    }

    public List<String> getTagsJson() {
        return tagsJson;
    }

    public void setTagsJson(List<String> tagsJson) {
        this.tagsJson = tagsJson;
    }

    public String getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(String difficulty) {
        this.difficulty = difficulty;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
