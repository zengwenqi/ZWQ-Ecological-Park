-- 内容计量：文章阅读/点赞、曲目播放/点赞、食记阅读量入库为冗余计数列，
-- 榜单排序与管理端维护直接读写这些列；点赞行为仍以明细表为准（幂等去重），
-- 列值由点赞接口实时同步，存量数据下方回填。

ALTER TABLE article
    ADD COLUMN view_count BIGINT NOT NULL DEFAULT 0 COMMENT '阅读量' AFTER no,
    ADD COLUMN like_count BIGINT NOT NULL DEFAULT 0 COMMENT '点赞量' AFTER view_count;

ALTER TABLE music_track
    ADD COLUMN play_count BIGINT NOT NULL DEFAULT 0 COMMENT '播放量' AFTER category,
    ADD COLUMN like_count BIGINT NOT NULL DEFAULT 0 COMMENT '点赞量（红心数）' AFTER play_count;

ALTER TABLE food_checkin
    ADD COLUMN view_count BIGINT NOT NULL DEFAULT 0 COMMENT '阅读量' AFTER want_count;

-- 存量点赞回填：文章（moment_like 明细）、曲目（liked 歌单关联）、食记（food_like 明细）
-- 注：article 为 utf8mb4_unicode_ci、moment_like 为 utf8mb4_0900_ai_ci，比较时显式统一排序规则
UPDATE article a SET like_count = (
    SELECT COUNT(*) FROM moment_like l
    WHERE l.target_type = 'article' AND l.target_id COLLATE utf8mb4_unicode_ci = a.id
);

UPDATE music_track t SET like_count = (
    SELECT COUNT(*) FROM playlist_track pt
    INNER JOIN playlist p ON p.id = pt.playlist_id
    WHERE pt.track_id = t.id AND p.kind = 'liked' AND p.deleted = 0
);

UPDATE food_checkin c SET like_count = (
    SELECT COUNT(*) FROM food_like fl WHERE fl.checkin_id = c.id
);
