package com.agenthub.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 自定义大模型配置 {@code model_config}，DDL 见 V29。
 *
 * <p>{@code apiKeyCipher} 仅保存密文，任何对外接口都不返回明文。</p>
 */
@TableName("model_config")
public class ModelConfig {

    /** 来源：配置文件内置，启动时同步，网页端只读 */
    public static final String SOURCE_CONFIG = "config";

    /** 来源：网页创建 */
    public static final String SOURCE_WEB = "web";

    @TableId(type = IdType.INPUT)
    private String id;

    private String name;

    private String baseUrl;

    /** API Key 密文（AES/GCM） */
    private String apiKeyCipher;

    private String modelName;

    /** 所属用户；为 null 表示官方配置，所有用户可用 */
    private String ownerId;

    /** 来源：{@link #SOURCE_CONFIG} 配置文件内置 / {@link #SOURCE_WEB} 网页创建 */
    private String source;

    private Integer enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getApiKeyCipher() {
        return apiKeyCipher;
    }

    public void setApiKeyCipher(String apiKeyCipher) {
        this.apiKeyCipher = apiKeyCipher;
    }

    public String getModelName() {
        return modelName;
    }

    public void setModelName(String modelName) {
        this.modelName = modelName;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public Integer getEnabled() {
        return enabled;
    }

    public void setEnabled(Integer enabled) {
        this.enabled = enabled;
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
