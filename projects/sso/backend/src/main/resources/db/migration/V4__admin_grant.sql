-- 授权语义调整：sso_grant 从「用户自主同意」改为「管理员授予」
-- 没有授权记录的用户无法通过统一登录进入对应站点
ALTER TABLE `sso_grant`
  ADD COLUMN `granted_by` VARCHAR(64) NULL COMMENT '授权操作人（管理员账号ID）' AFTER `scopes`,
  ADD COLUMN `note`       VARCHAR(255) NULL COMMENT '授权备注' AFTER `granted_by`;

-- 存量记录视为系统授权，避免既有用户在升级后立即失去访问权
UPDATE `sso_grant` SET `granted_by` = 'system' WHERE `granted_by` IS NULL;

ALTER TABLE `sso_grant` MODIFY COLUMN `granted_by` VARCHAR(64) NOT NULL DEFAULT 'system';

ALTER TABLE `sso_grant` COMMENT = '管理员为用户开通的站点访问授权';
