-- 记录版本被设为生效前的状态，用于撤销回滚时还原（如草稿 -> 生效 -> 撤销后回到草稿）
ALTER TABLE `prompt_version`
    ADD COLUMN `previous_status` VARCHAR(16) NULL
        COMMENT '被设为生效前的状态，撤销回滚时据此还原' AFTER `status`;
