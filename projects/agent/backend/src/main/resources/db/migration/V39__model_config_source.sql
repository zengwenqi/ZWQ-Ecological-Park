-- 模型配置来源：config 表示由服务端配置文件内置（启动时同步），web 表示网页创建
ALTER TABLE `model_config`
    ADD COLUMN `source` VARCHAR(16) NOT NULL DEFAULT 'web' COMMENT '来源：config 配置文件内置 / web 网页创建' AFTER `owner_id`,
    ADD KEY `idx_model_config_source` (`source`);
