-- 通知免打扰时段（批次 K-3）：按类型配置 HH:mm 区间，跨零点自动识别
ALTER TABLE notification_preference
    ADD COLUMN dnd_enabled TINYINT NOT NULL DEFAULT 0 COMMENT '是否启用免打扰' AFTER in_app,
    ADD COLUMN dnd_start VARCHAR(5) NULL COMMENT '免打扰开始时间 HH:mm（东八区）' AFTER dnd_enabled,
    ADD COLUMN dnd_end VARCHAR(5) NULL COMMENT '免打扰结束时间 HH:mm（东八区）' AFTER dnd_start;
