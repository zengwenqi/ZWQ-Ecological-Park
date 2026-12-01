package com.agenthub.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 系统自检历史 {@code system_check_record}，DDL 见 05 §4.10。
 */
@TableName("system_check_record")
public class SystemCheckRecord {

    @TableId(type = IdType.INPUT)
    private String id;

    private String status;

    private Integer dbOk;

    private Long dbLatencyMs;

    private Integer redisOk;

    private Long redisLatencyMs;

    private Long heapUsedMb;

    private Long heapMaxMb;

    private Integer threadCount;

    private Integer alertFlag;

    private String alertReason;

    private LocalDateTime checkedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getDbOk() {
        return dbOk;
    }

    public void setDbOk(Integer dbOk) {
        this.dbOk = dbOk;
    }

    public Long getDbLatencyMs() {
        return dbLatencyMs;
    }

    public void setDbLatencyMs(Long dbLatencyMs) {
        this.dbLatencyMs = dbLatencyMs;
    }

    public Integer getRedisOk() {
        return redisOk;
    }

    public void setRedisOk(Integer redisOk) {
        this.redisOk = redisOk;
    }

    public Long getRedisLatencyMs() {
        return redisLatencyMs;
    }

    public void setRedisLatencyMs(Long redisLatencyMs) {
        this.redisLatencyMs = redisLatencyMs;
    }

    public Long getHeapUsedMb() {
        return heapUsedMb;
    }

    public void setHeapUsedMb(Long heapUsedMb) {
        this.heapUsedMb = heapUsedMb;
    }

    public Long getHeapMaxMb() {
        return heapMaxMb;
    }

    public void setHeapMaxMb(Long heapMaxMb) {
        this.heapMaxMb = heapMaxMb;
    }

    public Integer getThreadCount() {
        return threadCount;
    }

    public void setThreadCount(Integer threadCount) {
        this.threadCount = threadCount;
    }

    public Integer getAlertFlag() {
        return alertFlag;
    }

    public void setAlertFlag(Integer alertFlag) {
        this.alertFlag = alertFlag;
    }

    public String getAlertReason() {
        return alertReason;
    }

    public void setAlertReason(String alertReason) {
        this.alertReason = alertReason;
    }

    public LocalDateTime getCheckedAt() {
        return checkedAt;
    }

    public void setCheckedAt(LocalDateTime checkedAt) {
        this.checkedAt = checkedAt;
    }
}
