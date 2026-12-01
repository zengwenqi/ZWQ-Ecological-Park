-- 公告状态机与置顶（批次 K-2）：支持草稿、定时发布与置顶排序
ALTER TABLE system_announcement
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'published' COMMENT 'draft|scheduled|published' AFTER level,
    ADD COLUMN publish_at DATETIME(3) NULL COMMENT '定时发布时间（UTC），published 时为实际发布时间' AFTER publisher_name,
    ADD COLUMN pinned TINYINT NOT NULL DEFAULT 0 COMMENT '是否置顶' AFTER publish_at,
    ADD KEY idx_announcement_status (status, publish_at);
