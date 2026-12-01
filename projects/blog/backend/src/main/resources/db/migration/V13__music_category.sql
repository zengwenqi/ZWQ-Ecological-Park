-- 音乐分类：音乐广场改版引入栏目化分类，历史曲目归入「未分类」。
ALTER TABLE `music_track`
    ADD COLUMN `category` VARCHAR(32) NOT NULL DEFAULT 'other' COMMENT '分类：chinese/japanese/korean/western/anime/pure/other' AFTER `artist`;

-- 管理端/用户上传共用同一套分类枚举，前端据此渲染筛选标签
