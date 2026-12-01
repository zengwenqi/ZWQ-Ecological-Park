-- 食记：好店 / 踩雷 / 待打卡
-- 设计要点：
-- 1. food_spot 是店铺档案，同一家店可被多人打卡复用（按 名称+城市+地址 去重）；
-- 2. food_checkin 是打卡记录，verdict 只有 good / bad，visibility 区分公开与私有；
-- 3. food_like 点赞，唯一索引保证幂等；
-- 4. food_want 待打卡清单，属于用户私有数据，不进公共流。

CREATE TABLE IF NOT EXISTS food_spot (
    id              CHAR(26)     NOT NULL COMMENT 'ULID',
    user_id         BIGINT       NOT NULL COMMENT '首次建档用户',
    name            VARCHAR(80)  NOT NULL COMMENT '店名',
    address         VARCHAR(200) NULL COMMENT '地址',
    city            VARCHAR(40)  NULL COMMENT '城市',
    latitude        DECIMAL(10, 7) NULL COMMENT 'GCJ-02 纬度',
    longitude       DECIMAL(10, 7) NULL COMMENT 'GCJ-02 经度',
    category        VARCHAR(40)  NULL COMMENT '品类：火锅 / 日料 / 咖啡…',
    price_per_person INT         NULL COMMENT '人均消费（元）',
    created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    deleted         TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_food_spot_name (name, city),
    KEY idx_food_spot_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='美食店铺档案';

CREATE TABLE IF NOT EXISTS food_checkin (
    id           CHAR(26)      NOT NULL COMMENT 'ULID',
    spot_id      CHAR(26)      NOT NULL COMMENT '店铺 id',
    user_id      BIGINT        NOT NULL COMMENT '打卡用户',
    verdict      VARCHAR(10)   NOT NULL COMMENT 'good=推荐 bad=踩雷',
    rating       TINYINT       NULL COMMENT '1-5 星',
    content      VARCHAR(1000) NULL COMMENT '文字记录',
    media        JSON          NULL COMMENT '[{type:image|video,url}]',
    visibility   VARCHAR(10)   NOT NULL DEFAULT 'public' COMMENT 'public / private',
    like_count   INT           NOT NULL DEFAULT 0,
    want_count   INT           NOT NULL DEFAULT 0 COMMENT '被加入待打卡次数',
    created_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at   DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    deleted      TINYINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_food_checkin_feed (visibility, verdict, created_at),
    KEY idx_food_checkin_user (user_id, created_at),
    KEY idx_food_checkin_spot (spot_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='美食打卡记录';

CREATE TABLE IF NOT EXISTS food_like (
    id         CHAR(26)   NOT NULL COMMENT 'ULID',
    checkin_id CHAR(26)   NOT NULL,
    user_id    BIGINT     NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_food_like (checkin_id, user_id),
    KEY idx_food_like_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='食记点赞';

CREATE TABLE IF NOT EXISTS food_want (
    id                CHAR(26)     NOT NULL COMMENT 'ULID',
    user_id           BIGINT       NOT NULL,
    spot_id           CHAR(26)     NOT NULL,
    source_checkin_id CHAR(26)     NULL COMMENT '来源打卡，一键种草时记录',
    note              VARCHAR(200) NULL,
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_food_want (user_id, spot_id),
    KEY idx_food_want_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT ='待打卡清单';
