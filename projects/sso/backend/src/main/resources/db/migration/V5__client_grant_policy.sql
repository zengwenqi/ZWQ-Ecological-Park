-- 接入方维度的授权策略：
--   require_grant = 1：管理员授权制，管理员必须为账号开通访问权限才能登录该站点
--   require_grant = 0：用户自助确认制，登录后用户自己确认即可进入该站点
-- 存量接入方默认 1，保持上一版本的管理员授权语义不变。
ALTER TABLE `oidc_client`
  ADD COLUMN `require_grant` TINYINT(1) NOT NULL DEFAULT 1
  COMMENT '是否需要管理员授权：1 需要，0 用户自助确认' AFTER `enabled`;

ALTER TABLE `sso_grant`
  COMMENT = '站点访问授权记录（管理员开通或用户自助确认）';
