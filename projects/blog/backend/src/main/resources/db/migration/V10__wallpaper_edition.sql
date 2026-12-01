-- V10：站内背景增加「期数/栏目」维度。
-- 管理员可把一批背景归入「第一期 / 第二期 / 节日限定」等栏目，
-- 一键应用整期（各场景同时切换），也可一键清空回到站点原始默认背景。
-- 存量数据统一归入「默认」期，不影响已生效的场景背景。
ALTER TABLE blog_wallpaper
    ADD COLUMN edition VARCHAR(40) NOT NULL DEFAULT '默认' COMMENT '期数/栏目：如 默认/第一期/第二期';

ALTER TABLE blog_wallpaper
    ADD KEY idx_wallpaper_edition (edition);
