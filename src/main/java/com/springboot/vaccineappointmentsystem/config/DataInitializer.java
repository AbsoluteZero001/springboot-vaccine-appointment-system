package com.springboot.vaccineappointmentsystem.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

@Component
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        dropTypeColumnIfExists();
        migrateRoleColumn();
        migrateAuthSchema();
        seedAdminIfEmpty();
        seedVaccinesIfEmpty();
        seedVaccinePrices();
    }

    /**
     * Remove the stale 'type' column leftover from the old schema.
     * Hibernate ddl-auto:update only adds columns, never drops them.
     */
    private void dropTypeColumnIfExists() {
        try {
            jdbcTemplate.execute("ALTER TABLE sys_user DROP COLUMN type");
            log.info("已删除 sys_user 表中废弃的 type 列");
        } catch (Exception ignored) {
            // Column doesn't exist — nothing to do
        }
    }

    /**
     * After Hibernate ddl-auto:update adds the 'role' column, existing rows have role=NULL.
     * Fix them so role-based auth works correctly.
     */
    private void migrateRoleColumn() {
        try {
            // Check if role column exists (it might not if this is the first run)
            jdbcTemplate.queryForObject("SELECT role FROM sys_user LIMIT 1", String.class);
        } catch (Exception e) {
            return; // role column doesn't exist yet — Hibernate hasn't added it
        }
        int updated = jdbcTemplate.update(
                "UPDATE sys_user SET role = 'ROLE_ADMIN' WHERE username = 'admin' AND (role IS NULL OR role = '')");
        if (updated > 0) {
            log.info("已将 admin 的 role 迁移为 ROLE_ADMIN");
        }
        int usersFixed = jdbcTemplate.update(
                "UPDATE sys_user SET role = 'ROLE_USER' WHERE role IS NULL OR role = ''");
        if (usersFixed > 0) {
            log.info("已将 {} 个用户的 role 迁移为 ROLE_USER", usersFixed);
        }
    }

    /**
     * 最小化认证体系数据库迁移（幂等、非破坏性，保护历史用户数据）。
     */
    private void migrateAuthSchema() {
        try {
            // 1. 允许手机号为空（选填）
            String phoneNullable = jdbcTemplate.queryForObject(
                    "SELECT IS_NULLABLE FROM information_schema.COLUMNS " +
                            "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' AND COLUMN_NAME = 'phone'",
                    String.class);
            if ("NO".equalsIgnoreCase(phoneNullable)) {
                jdbcTemplate.execute("ALTER TABLE sys_user MODIFY COLUMN phone VARCHAR(20) NULL");
                log.info("已将 sys_user.phone 迁移为可空（选填）");
            }
        } catch (Exception e) {
            log.debug("跳过 sys_user.phone 可空检查: {}", e.getMessage());
        }

        try {
            // 2. 将空白字符串规范化为 NULL，避免 UNIQUE 索引冲突
            jdbcTemplate.update("UPDATE sys_user SET phone = NULL WHERE phone IS NOT NULL AND TRIM(phone) = ''");
            jdbcTemplate.update("UPDATE sys_user SET email = NULL WHERE email IS NOT NULL AND TRIM(email) = ''");

            // 3. 安全规范化现有邮箱为小写（仅在无大小写碰撞时执行）
            Integer emailCaseConflicts = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM (SELECT LOWER(TRIM(email)) AS e FROM sys_user " +
                            "WHERE email IS NOT NULL GROUP BY LOWER(TRIM(email)) HAVING COUNT(*) > 1) t",
                    Integer.class);
            if (emailCaseConflicts != null && emailCaseConflicts == 0) {
                jdbcTemplate.update("UPDATE sys_user SET email = LOWER(TRIM(email)) " +
                        "WHERE email IS NOT NULL AND BINARY email <> BINARY LOWER(TRIM(email))");
            } else if (emailCaseConflicts != null && emailCaseConflicts > 0) {
                log.warn("检测到 {} 组邮箱存在大小写重复，跳过自动小写规范化与唯一索引创建，请管理员手动排查", emailCaseConflicts);
            }

            // 4. 确保 email 唯一索引存在
            Integer emailUniqueIdxCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.STATISTICS " +
                            "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_user' " +
                            "AND COLUMN_NAME = 'email' AND NON_UNIQUE = 0",
                    Integer.class);
            if (emailUniqueIdxCount != null && emailUniqueIdxCount == 0
                    && (emailCaseConflicts == null || emailCaseConflicts == 0)) {
                jdbcTemplate.execute("ALTER TABLE sys_user ADD UNIQUE KEY uk_sys_user_email (email)");
                log.info("已为 sys_user.email 添加唯一索引 uk_sys_user_email");
            }

            // 5. 确保 account_status 与 create_time 索引存在
            ensureIndex("sys_user", "idx_sys_user_account_status", "account_status");
            ensureIndex("sys_user", "idx_sys_user_create_time", "create_time");
        } catch (Exception e) {
            log.warn("sys_user 索引/规范化迁移提示: {}", e.getMessage());
        }

        try {
            // 6. 填充新增字段默认值并兼容历史用户状态
            jdbcTemplate.update("UPDATE sys_user SET phone_verified = 0 WHERE phone_verified IS NULL");
            jdbcTemplate.update("UPDATE sys_user SET token_version = 0 WHERE token_version IS NULL");
            jdbcTemplate.update(
                    "UPDATE sys_user SET account_status = 'DISABLED' " +
                            "WHERE (account_status IS NULL OR account_status = '') AND status = 0");
            jdbcTemplate.update(
                    "UPDATE sys_user SET account_status = 'PENDING_VERIFICATION' " +
                            "WHERE (account_status IS NULL OR account_status = '') AND status = 1 " +
                            "AND email IS NOT NULL AND email <> '' AND (email_verified IS NULL OR email_verified = 0)");
            jdbcTemplate.update(
                    "UPDATE sys_user SET account_status = 'ACTIVE' " +
                            "WHERE account_status IS NULL OR account_status = ''");
        } catch (Exception e) {
            log.warn("sys_user 状态字段迁移提示: {}", e.getMessage());
        }
    }

    private void ensureIndex(String tableName, String indexName, String columnName) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.STATISTICS " +
                            "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME = ?",
                    Integer.class, tableName, indexName);
            if (count != null && count == 0) {
                jdbcTemplate.execute("CREATE INDEX " + indexName + " ON " + tableName + " (" + columnName + ")");
                log.info("已为 {}.{} 创建索引 {}", tableName, columnName, indexName);
            }
        } catch (Exception e) {
            log.debug("索引 {} 检查跳过: {}", indexName, e.getMessage());
        }
    }

    private void seedAdminIfEmpty() {
        try {
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sys_user WHERE role = 'ROLE_ADMIN'", Long.class);
            if (count != null && count > 0) {
                log.info("管理员账户已存在 ({} 个)，跳过初始化", count);
                return;
            }
        } catch (Exception e) {
            log.info("sys_user 表不存在或为空，开始初始化管理员账户...");
        }

        try {
            jdbcTemplate.update(
                    "INSERT IGNORE INTO sys_user (username, password, phone, phone_verified, email_verified, role, status, account_status, token_version, create_time, update_time) " +
                            "VALUES ('admin', '$2b$10$o1DD40tNdnPaRQ0hW8pbT.l5/Ao3/EtvOcHU9p0rrpp/fiD/ST3Uq', NULL, 0, 0, 'ROLE_ADMIN', 1, 'ACTIVE', 0, NOW(), NOW())");
            log.info("默认管理员账户已创建: admin / admin123");
        } catch (Exception e) {
            log.warn("管理员账户创建失败: {}", e.getMessage());
        }
    }

    private void seedVaccinesIfEmpty() {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM vaccine", Integer.class);
            if (count != null && count >= 46) {
                log.info("疫苗数据完整 ({} 种)，跳过初始化", count);
                return;
            }
            log.info("疫苗数据不完整 (当前 {} 种)，执行同步...", count);
        } catch (Exception e) {
            log.info("vaccine 表不存在或为空，开始初始化疫苗数据...");
        }

        try {
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
            populator.addScript(new ClassPathResource("database/data-vaccines.sql"));
            populator.setContinueOnError(false);
            populator.execute(dataSource);
            Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM vaccine", Integer.class);
            if (count != null && count > 0) {
                log.info("疫苗数据同步完成，当前共 {} 种疫苗", count);
            } else {
                log.error("疫苗数据同步失败：数据文件执行后疫苗表仍为空，请检查 data-vaccines.sql");
            }
        } catch (Exception e) {
            log.error("疫苗数据初始化失败: {}", e.getMessage(), e);
        }
    }

    private void seedVaccinePrices() {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM vaccine WHERE price IS NOT NULL", Integer.class);
            if (count != null && count >= 46) {
                return; // all prices already set
            }
            log.info("初始化疫苗价格...");
            Object[][] prices = {
                    {1, 128.00}, {2, 168.00}, {3, 118.00}, {4, 158.00}, {5, 198.00},
                    {6, 248.00}, {7, 298.00}, {8, 3980.00}, {9, 2480.00}, {10, 980.00},
                    {11, 168.00}, {12, 128.00}, {13, 328.00}, {14, 728.00}, {15, 1628.00},
                    {16, 0.00}, {17, 288.00}, {18, 168.00}, {19, 158.00}, {20, 0.00},
                    {21, 0.00}, {22, 0.00}, {23, 0.00}, {24, 0.00}, {25, 0.00},
                    {26, 0.00}, {27, 0.00}, {28, 158.00}, {29, 198.00}, {30, 328.00},
                    {31, 268.00}, {32, 628.00}, {33, 258.00}, {34, 198.00}, {35, 1388.00},
                    {36, 0.00}, {37, 0.00}, {38, 188.00}, {39, 0.00}, {40, 1280.00},
                    {41, 148.00}, {42, 248.00}, {43, 288.00}, {44, 0.00}, {45, 0.00},
                    {46, 398.00}
            };
            for (Object[] p : prices) {
                jdbcTemplate.update("UPDATE vaccine SET price = ? WHERE id = ?", p[1], p[0]);
            }
            log.info("疫苗价格初始化完成");
        } catch (Exception e) {
            log.warn("疫苗价格初始化跳过: {}", e.getMessage());
        }
    }
}
