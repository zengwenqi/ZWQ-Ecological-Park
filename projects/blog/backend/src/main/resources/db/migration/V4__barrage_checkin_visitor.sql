-- 弹幕 / 打卡接入匿名访客，与评论、点赞保持同一套 X-Visitor-Id 归属
-- 弹幕直接可见（status=1），审核面板后续再补

ALTER TABLE barrage
    MODIFY COLUMN user_id BIGINT NULL,
    ADD COLUMN visitor_id VARCHAR(64) NULL AFTER user_id,
    MODIFY COLUMN status TINYINT NOT NULL DEFAULT 1 COMMENT '0 待审 1 通过 2 拒绝',
    ADD KEY idx_barrage_visitor (visitor_id, created_at);

ALTER TABLE checkin
    MODIFY COLUMN user_id BIGINT NULL,
    ADD COLUMN visitor_id VARCHAR(64) NULL AFTER user_id,
    ADD COLUMN nickname VARCHAR(32) NOT NULL DEFAULT '匿名访客' AFTER visitor_id,
    DROP INDEX uk_checkin_user_date,
    ADD UNIQUE KEY uk_checkin_visitor_date (visitor_id, checkin_date);
