-- 音乐曲库：音频对象存 MinIO，数据库只记录元信息，站长可在管理端上传与删除

CREATE TABLE IF NOT EXISTS music_track (
    id CHAR(26) NOT NULL COMMENT 'ULID 主键',
    title VARCHAR(64) NOT NULL COMMENT '曲名',
    artist VARCHAR(64) NOT NULL DEFAULT '' COMMENT '艺人',
    object_key VARCHAR(200) NOT NULL COMMENT 'MinIO 对象键，形如 music/2026/11/xxx.mp3',
    content_type VARCHAR(64) NOT NULL COMMENT '音频 MIME',
    size_bytes BIGINT NOT NULL DEFAULT 0 COMMENT '文件字节数',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常，1 已删',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_music_track_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '音乐曲库';
