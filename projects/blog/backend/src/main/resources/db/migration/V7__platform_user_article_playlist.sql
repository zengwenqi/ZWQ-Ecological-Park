-- 平台化改造：用户镜像、文章入库、歌单体系、曲库审核与封面

-- 用户镜像：Agent 身份中心的只读副本，首次登录时 upsert，不做用户 CRUD
CREATE TABLE IF NOT EXISTS blog_user (
    id            BIGINT       NOT NULL COMMENT 'Agent 用户 ID（JWT sub）',
    username      VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '登录名',
    nickname      VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '昵称',
    email         VARCHAR(128) NOT NULL DEFAULT '' COMMENT '邮箱',
    avatar_url    VARCHAR(255) NOT NULL DEFAULT '' COMMENT '头像地址',
    role          VARCHAR(16)  NOT NULL DEFAULT 'user' COMMENT 'user / admin',
    last_login_at DATETIME(3)  NULL COMMENT '最近登录时间',
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_blog_user_role (role)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户镜像（来自 Agent 身份中心）';

-- 文章：正文入库，构建时快照为 markdown 供 Astro 静态生成
CREATE TABLE IF NOT EXISTS article (
    id             CHAR(26)     NOT NULL COMMENT 'ULID 主键',
    slug           VARCHAR(160) NOT NULL COMMENT 'URL 短名，唯一',
    title          VARCHAR(200) NOT NULL COMMENT '标题',
    description    VARCHAR(500) NOT NULL DEFAULT '' COMMENT '摘要',
    content_md     MEDIUMTEXT   NOT NULL COMMENT 'Markdown 正文',
    type           VARCHAR(16)  NOT NULL DEFAULT 'article' COMMENT 'article / note / log',
    tags           JSON         NULL COMMENT '标签数组',
    cover          VARCHAR(255) NOT NULL DEFAULT '' COMMENT '封面地址',
    no             INT          NULL COMMENT '文章编号',
    author_user_id BIGINT       NULL COMMENT '作者 Agent 用户 ID，NULL 视为站长',
    status         VARCHAR(16)  NOT NULL DEFAULT 'draft' COMMENT 'draft / review / published / rejected',
    reject_reason  VARCHAR(255) NOT NULL DEFAULT '' COMMENT '驳回原因',
    published_at   DATETIME(3)  NULL COMMENT '发布时间',
    deleted        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常，1 已删',
    created_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_article_slug (slug),
    KEY idx_article_status_time (status, published_at),
    KEY idx_article_author (author_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '文章';

-- 歌单：system（系统默认，owner=0）/ liked（我喜欢的音乐）/ custom（用户自建，可多个）
CREATE TABLE IF NOT EXISTS playlist (
    id            CHAR(26)     NOT NULL COMMENT 'ULID 主键',
    owner_user_id BIGINT       NOT NULL COMMENT '归属用户；系统歌单固定 0',
    kind          VARCHAR(16)  NOT NULL DEFAULT 'custom' COMMENT 'system / liked / custom',
    name          VARCHAR(80)  NOT NULL COMMENT '歌单名',
    description   VARCHAR(255) NOT NULL DEFAULT '' COMMENT '简介',
    cover_url     VARCHAR(255) NOT NULL DEFAULT '' COMMENT '封面地址',
    visibility    TINYINT      NOT NULL DEFAULT 0 COMMENT '0 私有，1 公开',
    sort          INT          NOT NULL DEFAULT 0 COMMENT '展示排序',
    deleted       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常，1 已删',
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_playlist_owner_kind (owner_user_id, kind),
    KEY idx_playlist_public (visibility, kind)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '歌单';

-- 歌单曲目：position 控制播放顺序
CREATE TABLE IF NOT EXISTS playlist_track (
    id          CHAR(26) NOT NULL COMMENT 'ULID 主键',
    playlist_id CHAR(26) NOT NULL COMMENT '歌单 ID',
    track_id    CHAR(26) NOT NULL COMMENT '曲目 ID',
    position    INT      NOT NULL DEFAULT 0 COMMENT '排序位',
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_playlist_track (playlist_id, track_id),
    KEY idx_pt_playlist_pos (playlist_id, position)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '歌单曲目';

-- 曲库扩展：封面、上传者、审核状态
ALTER TABLE music_track
    ADD COLUMN cover_key     VARCHAR(200) NOT NULL DEFAULT '' COMMENT '封面对象键，形如 covers/2026/11/xxx.jpg' AFTER object_key,
    ADD COLUMN owner_user_id BIGINT       NULL COMMENT '上传者 Agent 用户 ID，NULL 视为站长' AFTER cover_key,
    ADD COLUMN status        TINYINT      NOT NULL DEFAULT 1 COMMENT '0 待审 / 1 通过 / 2 驳回 / 3 下架' AFTER owner_user_id,
    ADD COLUMN review_note   VARCHAR(255) NOT NULL DEFAULT '' COMMENT '审核备注';

-- 系统默认公开歌单：访客可听
INSERT INTO playlist (id, owner_user_id, kind, name, description, cover_url, visibility, sort, deleted)
SELECT '00000000000000000000000000', 0, 'system', '默认歌单', '站长维护的公开歌单，所有访客都可以收听', '', 1, 0, 0
WHERE NOT EXISTS (
    SELECT 1 FROM playlist WHERE owner_user_id = 0 AND kind = 'system' AND deleted = 0
);
