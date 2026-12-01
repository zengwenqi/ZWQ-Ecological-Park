-- 接入方审批：新声明的站点默认待审批，管理员在管理台通过后才可发起登录
ALTER TABLE `oidc_client`
  ADD COLUMN `review_status` VARCHAR(16)  NOT NULL DEFAULT 'approved' COMMENT 'pending / approved / rejected',
  ADD COLUMN `review_note`   VARCHAR(255)     NULL COMMENT '审批意见',
  ADD COLUMN `reviewed_at`   DATETIME         NULL,
  ADD COLUMN `reviewed_by`   VARCHAR(40)      NULL;

CREATE INDEX `idx_sso_grant_client` ON `sso_grant` (`client_id`);
