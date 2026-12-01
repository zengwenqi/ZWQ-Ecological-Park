-- 系统自检历史（批次 M-2）：定时记录探测结果，超阈值时写入告警原因
CREATE TABLE IF NOT EXISTS system_check_record (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    status VARCHAR(16) NOT NULL COMMENT 'up / degraded',
    db_ok TINYINT NOT NULL COMMENT '数据库是否可用',
    db_latency_ms BIGINT NOT NULL COMMENT '数据库探测耗时',
    redis_ok TINYINT NOT NULL COMMENT 'Redis 是否可用',
    redis_latency_ms BIGINT NOT NULL COMMENT 'Redis 探测耗时',
    heap_used_mb BIGINT NOT NULL COMMENT 'JVM 堆已用（MB）',
    heap_max_mb BIGINT NOT NULL COMMENT 'JVM 堆上限（MB）',
    thread_count INT NOT NULL COMMENT '线程数',
    alert_flag TINYINT NOT NULL DEFAULT 0 COMMENT '1 表示触发阈值告警',
    alert_reason VARCHAR(200) NULL COMMENT '告警原因',
    checked_at DATETIME(3) NOT NULL COMMENT '检测时间（UTC）',
    PRIMARY KEY (id),
    KEY idx_system_check_checked (checked_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '系统自检历史';
