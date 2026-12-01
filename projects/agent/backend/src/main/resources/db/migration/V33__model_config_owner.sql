-- 模型配置区分官方与个人：owner_id 为空表示官方配置（所有用户可用），否则仅属主可用
ALTER TABLE `model_config`
    ADD COLUMN `owner_id` VARCHAR(26) NULL COMMENT '所属用户；NULL 表示官方配置' AFTER `model_name`,
    ADD KEY `idx_model_config_owner` (`owner_id`);
