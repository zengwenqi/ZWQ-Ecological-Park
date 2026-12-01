-- 系统告警外部通道配置（批次 N-3）：单行配置，webhook 与静默时段
CREATE TABLE IF NOT EXISTS system_alert_setting (
    id VARCHAR(32) NOT NULL COMMENT '固定 default',
    enabled TINYINT NOT NULL DEFAULT 0 COMMENT '1 表示启用外部告警',
    webhook_url VARCHAR(500) NULL COMMENT '外部 Webhook 地址',
    quiet_start VARCHAR(5) NULL COMMENT '静默开始 HH:mm',
    quiet_end VARCHAR(5) NULL COMMENT '静默结束 HH:mm',
    updated_at DATETIME(3) NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '系统告警外部通道配置';

INSERT INTO system_alert_setting (id, enabled, updated_at)
VALUES ('default', 0, UTC_TIMESTAMP(3))
ON DUPLICATE KEY UPDATE id = id;
