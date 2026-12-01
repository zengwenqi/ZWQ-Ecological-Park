-- 博客互动服务初始 schema，见 docs/blog/04-技术架构.md §5
-- 文章正文不进数据库，文章只以 slug 出现在 target_id 中

CREATE TABLE IF NOT EXISTS moment (
    id            CHAR(26)    NOT NULL COMMENT 'ULID',
    user_id       BIGINT      NOT NULL,
    content       TEXT        NOT NULL,
    images        JSON        NULL,
    mood          VARCHAR(32) NULL,
    like_count    INT         NOT NULL DEFAULT 0,
    comment_count INT         NOT NULL DEFAULT 0,
    status        TINYINT     NOT NULL DEFAULT 1 COMMENT '0 待审 1 通过 2 拒绝',
    deleted       TINYINT     NOT NULL DEFAULT 0,
    created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_moment_created (created_at),
    KEY idx_moment_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS moment_comment (
    id          CHAR(26)    NOT NULL COMMENT 'ULID',
    target_type VARCHAR(16) NOT NULL COMMENT 'article / moment',
    target_id   VARCHAR(64) NOT NULL COMMENT '文章 slug 或动态 id',
    root_id     CHAR(26)    NULL COMMENT '根评论，为空表示自身是根',
    parent_id   CHAR(26)    NULL COMMENT '直接父评论',
    user_id     BIGINT      NOT NULL,
    content     VARCHAR(1000) NOT NULL,
    like_count  INT         NOT NULL DEFAULT 0,
    status      TINYINT     NOT NULL DEFAULT 1 COMMENT '0 待审 1 通过 2 拒绝',
    deleted     TINYINT     NOT NULL DEFAULT 0,
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_comment_target (target_type, target_id, created_at),
    KEY idx_comment_root (root_id),
    KEY idx_comment_user (user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS moment_like (
    id          CHAR(26)    NOT NULL COMMENT 'ULID',
    target_type VARCHAR(16) NOT NULL COMMENT 'article / moment / comment',
    target_id   VARCHAR(64) NOT NULL,
    user_id     BIGINT      NOT NULL,
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_like_target_user (target_type, target_id, user_id),
    KEY idx_like_target (target_type, target_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS checkin (
    id           CHAR(26)   NOT NULL COMMENT 'ULID',
    user_id      BIGINT     NOT NULL,
    checkin_date DATE       NOT NULL,
    streak       INT        NOT NULL DEFAULT 1 COMMENT '含当日的连续天数',
    note         VARCHAR(120) NULL,
    created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_checkin_user_date (user_id, checkin_date),
    KEY idx_checkin_date (checkin_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS barrage (
    id         CHAR(26)     NOT NULL COMMENT 'ULID',
    user_id    BIGINT       NOT NULL,
    nickname   VARCHAR(64)  NOT NULL COMMENT '冗余昵称，避免展示时回查用户表',
    content    VARCHAR(120) NOT NULL,
    color      VARCHAR(16)  NOT NULL DEFAULT '#FF7BA9',
    status     TINYINT      NOT NULL DEFAULT 0 COMMENT '0 待审 1 通过 2 拒绝',
    deleted    TINYINT      NOT NULL DEFAULT 0,
    created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_barrage_created (created_at),
    KEY idx_barrage_status (status, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS user_follow (
    id          CHAR(26)    NOT NULL COMMENT 'ULID',
    follower_id BIGINT      NOT NULL COMMENT '关注者',
    followee_id BIGINT      NOT NULL COMMENT '被关注者',
    created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_follow_pair (follower_id, followee_id),
    KEY idx_follow_followee (followee_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
