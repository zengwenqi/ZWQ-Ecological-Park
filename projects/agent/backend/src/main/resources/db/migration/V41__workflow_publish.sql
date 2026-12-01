ALTER TABLE `workflow`
    ADD COLUMN `published_at` DATETIME(3) NULL COMMENT '最近一次发布时间（UTC），草稿态为 NULL' AFTER `status`;
