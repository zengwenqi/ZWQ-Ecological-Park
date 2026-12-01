package com.agenthub.attachment.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 文档表 {@code document}，DDL 见 05 §4.3。
 *
 * <p>对话附件以 {@code kind=temp} 知识库下的文档形式存在，{@code status=ready} 后才可发送。</p>
 */
@TableName("document")
public class Document {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_PARSING = "parsing";
    public static final String STATUS_CHUNKING = "chunking";
    public static final String STATUS_EMBEDDING = "embedding";
    public static final String STATUS_INDEXING = "indexing";
    public static final String STATUS_READY = "ready";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_DELETED = "deleted";

    /** 入库尚未结束的状态，前端据此轮询文档详情 */
    public static boolean isProcessing(String status) {
        return STATUS_PENDING.equals(status)
                || STATUS_PARSING.equals(status)
                || STATUS_CHUNKING.equals(status)
                || STATUS_EMBEDDING.equals(status)
                || STATUS_INDEXING.equals(status);
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String kbId;

    private String ownerId;

    private String name;

    private String ext;

    private String mime;

    private Long sizeBytes;

    private String sha256;

    private String storagePath;

    private Integer pageCount;

    /** 0 自动识别扫描件；1 用户强制 OCR */
    private Integer ocrFlag;

    /** OCR 因页数上限只处理了部分页面时置 1 */
    private Integer ocrTruncated;

    /** OCR 实际处理页数，用于前端提示「仅识别前 N 页」 */
    private Integer ocrProcessedPages;

    private String status;

    private String errorCode;

    private String errorMessage;

    private Integer indexVersion;

    private LocalDateTime parsedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime deletedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getKbId() {
        return kbId;
    }

    public void setKbId(String kbId) {
        this.kbId = kbId;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getExt() {
        return ext;
    }

    public void setExt(String ext) {
        this.ext = ext;
    }

    public String getMime() {
        return mime;
    }

    public void setMime(String mime) {
        this.mime = mime;
    }

    public Long getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(Long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public void setStoragePath(String storagePath) {
        this.storagePath = storagePath;
    }

    public Integer getPageCount() {
        return pageCount;
    }

    public void setPageCount(Integer pageCount) {
        this.pageCount = pageCount;
    }

    public Integer getOcrFlag() {
        return ocrFlag;
    }

    public void setOcrFlag(Integer ocrFlag) {
        this.ocrFlag = ocrFlag;
    }

    public Integer getOcrTruncated() {
        return ocrTruncated;
    }

    public void setOcrTruncated(Integer ocrTruncated) {
        this.ocrTruncated = ocrTruncated;
    }

    public Integer getOcrProcessedPages() {
        return ocrProcessedPages;
    }

    public void setOcrProcessedPages(Integer ocrProcessedPages) {
        this.ocrProcessedPages = ocrProcessedPages;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Integer getIndexVersion() {
        return indexVersion;
    }

    public void setIndexVersion(Integer indexVersion) {
        this.indexVersion = indexVersion;
    }

    public LocalDateTime getParsedAt() {
        return parsedAt;
    }

    public void setParsedAt(LocalDateTime parsedAt) {
        this.parsedAt = parsedAt;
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

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }
}
