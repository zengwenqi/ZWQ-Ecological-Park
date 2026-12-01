-- 系统告警通道多路复用（批次 O-3）：支持多 Webhook 与按严重级别分流
CREATE TABLE IF NOT EXISTS system_alert_channel (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    name VARCHAR(64) NOT NULL COMMENT '通道名称',
    webhook_url VARCHAR(500) NOT NULL COMMENT 'Webhook 地址，http/https',
    min_level VARCHAR(16) NOT NULL DEFAULT 'warning' COMMENT '最低接收级别 info/warning/error',
    enabled TINYINT NOT NULL DEFAULT 1 COMMENT '1 表示启用',
    last_sent_at DATETIME(3) NULL COMMENT '最近发送时间（UTC）',
    last_status VARCHAR(16) NULL COMMENT '最近发送结果 ok/fail',
    created_at DATETIME(3) NOT NULL COMMENT '创建时间（UTC）',
    updated_at DATETIME(3) NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    KEY idx_alert_channel_enabled (enabled, min_level)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '系统告警通道';

-- 兼容 N-3 的单通道配置：原地址非空时迁移为一条默认通道，避免升级后丢失
INSERT INTO system_alert_channel (id, name, webhook_url, min_level, enabled, created_at, updated_at)
SELECT 'migrated-default', '默认通道', s.webhook_url, 'warning', 1, UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)
FROM system_alert_setting s
WHERE s.id = 'default'
  AND s.webhook_url IS NOT NULL
  AND s.webhook_url <> ''
  AND NOT EXISTS (SELECT 1 FROM system_alert_channel c WHERE c.id = 'migrated-default');
