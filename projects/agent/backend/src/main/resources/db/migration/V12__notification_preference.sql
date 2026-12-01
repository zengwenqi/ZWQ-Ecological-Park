-- 通知偏好（批次 J-2）：每类通知一条记录，缺省视为开启
CREATE TABLE IF NOT EXISTS notification_preference (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    user_id VARCHAR(32) NOT NULL COMMENT '用户 ID',
    type VARCHAR(32) NOT NULL COMMENT 'quota|security|eval|workflow|system',
    in_app TINYINT NOT NULL DEFAULT 1 COMMENT '是否接收站内通知，1 开启 0 关闭',
    updated_at DATETIME(3) NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_notification_pref (user_id, type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '站内通知偏好';
