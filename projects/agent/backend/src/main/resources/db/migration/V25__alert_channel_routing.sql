-- 批次 P-2：告警通道路由增强，支持关键字过滤与通道级静默时段
ALTER TABLE system_alert_channel
    ADD COLUMN keyword VARCHAR(200) NULL COMMENT '关键字过滤，逗号分隔，匹配告警原因' AFTER min_level,
    ADD COLUMN quiet_start VARCHAR(5) NULL COMMENT '通道静默开始 HH:mm（东八区）' AFTER keyword,
    ADD COLUMN quiet_end VARCHAR(5) NULL COMMENT '通道静默结束 HH:mm（东八区）' AFTER quiet_start;
