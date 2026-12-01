-- V9：站内背景从「全站唯一」升级为「按场景独立生效」。
-- scene：使用场景；tone：画面色调（color 原图彩色 / mono 灰阶氛围）。
-- active 的语义由全局唯一调整为同一 scene 内唯一，由服务层事务保证。
ALTER TABLE blog_wallpaper
    ADD COLUMN scene VARCHAR(32) NOT NULL DEFAULT 'global' COMMENT '使用场景：global/home/wall/moments/reading/music/about/space',
    ADD COLUMN tone  VARCHAR(10) NOT NULL DEFAULT 'color'  COMMENT '画面色调：color 彩色 / mono 灰阶';

ALTER TABLE blog_wallpaper
    ADD KEY idx_wallpaper_scene_active (scene, active);
