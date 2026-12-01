-- 自定义大模型配置：管理员维护 baseUrl/apiKey/modelName，用户可在对话中选择
CREATE TABLE IF NOT EXISTS `model_config` (
    `id`             VARCHAR(26)  NOT NULL COMMENT '配置标识',
    `name`           VARCHAR(64)  NOT NULL COMMENT '展示名称',
    `base_url`       VARCHAR(512) NOT NULL COMMENT 'OpenAI 兼容接口地址',
    `api_key_cipher` TEXT         NOT NULL COMMENT 'API Key 密文（AES/GCM）',
    `model_name`     VARCHAR(128) NOT NULL COMMENT '模型名',
    `enabled`        TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '1 启用 0 停用',
    `created_at`     DATETIME(3)  NOT NULL COMMENT '创建时间（UTC）',
    `updated_at`     DATETIME(3)  NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (`id`),
    KEY `idx_model_config_enabled` (`enabled`),
    KEY `idx_model_config_name` (`name`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '自定义大模型配置';

ALTER TABLE `conversation`
    ADD COLUMN `default_model_id` VARCHAR(26) NULL COMMENT '会话默认自定义模型' AFTER `default_mode`;
