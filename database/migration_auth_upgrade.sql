-- ============================================================================
-- 最小化数据库迁移脚本：用户认证体系升级（保留所有现有用户与业务数据）
-- 适用版本：MySQL 8.0+
-- 执行前建议先备份 sys_user 表
-- ============================================================================

USE `vaccine_appointment_db`;

-- 1. 允许手机号为空（选填）
ALTER TABLE `sys_user`
    MODIFY COLUMN `phone` VARCHAR(20) NULL COMMENT '手机号（选填，唯一）';

-- 2. 新增认证与安全字段（幂等添加请先检查，若列已存在可忽略对应行）
ALTER TABLE `sys_user`
    ADD COLUMN IF NOT EXISTS `phone_verified` INT NOT NULL DEFAULT 0 COMMENT '0=手机号未短信验证 1=已验证' AFTER `phone`,
    ADD COLUMN IF NOT EXISTS `account_status` VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/PENDING_VERIFICATION/DISABLED' AFTER `status`,
    ADD COLUMN IF NOT EXISTS `token_version` INT NOT NULL DEFAULT 0 COMMENT 'JWT版本号' AFTER `account_status`,
    ADD COLUMN IF NOT EXISTS `last_login_at` DATETIME NULL AFTER `token_version`,
    ADD COLUMN IF NOT EXISTS `last_login_ip` VARCHAR(64) NULL AFTER `last_login_at`;

-- 3. 空白字符串转 NULL，防止唯一索引冲突
UPDATE `sys_user` SET `phone` = NULL WHERE `phone` IS NOT NULL AND TRIM(`phone`) = '';
UPDATE `sys_user` SET `email` = NULL WHERE `email` IS NOT NULL AND TRIM(`email`) = '';

-- 4. 规范化现有邮箱为小写（先确认不存在大小写碰撞）
UPDATE `sys_user`
SET `email` = LOWER(TRIM(`email`))
WHERE `email` IS NOT NULL
  AND BINARY `email` <> BINARY LOWER(TRIM(`email`));

-- 5. 回填历史用户状态（兼容未绑定邮箱的历史正常用户）
UPDATE `sys_user`
SET `account_status` = CASE
    WHEN `status` = 0 THEN 'DISABLED'
    WHEN `email` IS NOT NULL AND `email` <> '' AND (`email_verified` IS NULL OR `email_verified` = 0) THEN 'PENDING_VERIFICATION'
    ELSE 'ACTIVE'
END;

-- 6. 唯一约束与索引（若已存在则跳过）
-- 若此前缺少邮箱唯一索引，执行：
-- ALTER TABLE `sys_user` ADD UNIQUE KEY `uk_sys_user_email` (`email`);
-- CREATE INDEX `idx_sys_user_account_status` ON `sys_user` (`account_status`);
-- CREATE INDEX `idx_sys_user_create_time` ON `sys_user` (`create_time`);

-- 7. 安全与邮件审计日志表
CREATE TABLE IF NOT EXISTS `security_audit_log`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT,
    `event_type`    VARCHAR(40)  NOT NULL,
    `client_ip`     VARCHAR(64)  DEFAULT NULL,
    `target_masked` VARCHAR(120) DEFAULT NULL,
    `user_id`       BIGINT       DEFAULT NULL,
    `success`       BIT(1)       NOT NULL DEFAULT 0,
    `detail`        VARCHAR(255) DEFAULT NULL,
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_sal_type_time` (`event_type`, `create_time`),
    INDEX `idx_sal_ip_time` (`client_ip`, `create_time`),
    INDEX `idx_sal_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
