-- 会话标签与归档（批次 K-4）：tags 以逗号分隔存储，归档会话默认不出现在主列表
ALTER TABLE conversation
    ADD COLUMN tags VARCHAR(200) NULL COMMENT '标签，逗号分隔，最多 5 个' AFTER title,
    ADD COLUMN archived TINYINT NOT NULL DEFAULT 0 COMMENT '1 表示已归档' AFTER pinned,
    ADD KEY idx_conversation_archived (user_id, archived);
