-- 站内背景公共配置：图片/视频多套风格，active 标记当前生效的一套
CREATE TABLE IF NOT EXISTS blog_wallpaper (
    id          CHAR(26)     NOT NULL COMMENT 'ULID 主键',
    name        VARCHAR(80)  NOT NULL DEFAULT '' COMMENT '风格名称，便于后台辨识',
    type        VARCHAR(10)  NOT NULL DEFAULT 'image' COMMENT 'image / video',
    object_key  VARCHAR(200) NOT NULL DEFAULT '' COMMENT 'MinIO 对象键，形如 wallpapers/2026/11/xxx.mp4',
    cover_key   VARCHAR(200) NOT NULL DEFAULT '' COMMENT '视频封面对象键，图片类型可为空',
    active      TINYINT      NOT NULL DEFAULT 0 COMMENT '0 待用 / 1 当前生效，全局唯一',
    size_bytes  BIGINT       NOT NULL DEFAULT 0 COMMENT '文件字节数，后台展示',
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_wallpaper_active (active)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '站内背景（图片/视频风格库）';
