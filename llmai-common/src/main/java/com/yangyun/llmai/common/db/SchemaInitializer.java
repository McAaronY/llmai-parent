package com.yangyun.llmai.common.db;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 数据库 Schema 初始化（对应 Go internal/database/database.go）。
 *
 * <p>
 * 启动时同步执行：幂等建表 → 兼容旧库补 role 列 → bots.token 唯一索引 → 种子数据（默认管理员 xiaoyang/admin）。在 Web 容器接受请求前完成，消除竞态。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SchemaInitializer {

    private final JdbcTemplate jdbcTemplate;
    private final PasswordEncoder passwordEncoder;

    @jakarta.annotation.PostConstruct
    public void init() {
        try {
            createTables();
            ensureRoleColumn();
            ensurePasswordVersionColumn();
            ensureBotsTokenUniqueIndex();
            seedAdmin();
            log.info("数据库 Schema 初始化完成");
        } catch (Exception e) {
            log.error("数据库初始化失败，应用退出", e);
            throw new IllegalStateException("数据库初始化失败：" + e.getMessage(), e);
        }
    }

    private void createTables() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS t_users (
                    user_id       BIGINT PRIMARY KEY,
                    username      VARCHAR(100),
                    chat_id       BIGINT,
                    token         TEXT,
                    first_message DATETIME NULL
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(100),
                    password VARCHAR(100),
                    role     VARCHAR(20) NOT NULL DEFAULT 'user'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS bots (
                    id     BIGINT AUTO_INCREMENT PRIMARY KEY,
                    token  TEXT,
                    active INT NOT NULL DEFAULT 1
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS user_message (
                    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
                    token        TEXT,
                    user_id      BIGINT NOT NULL,
                    message_id   BIGINT NOT NULL,
                    video_id     BIGINT NULL,
                    file_name    TEXT,
                    message_type VARCHAR(32),
                    content      TEXT,
                    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 日志预留表（当前仅建表未使用，保留占位）
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS logs (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
                    bot_token  TEXT,
                    type       VARCHAR(50),
                    content    TEXT,
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 博客文章表（blogs）：用户可发布、编辑、删除自己的文章
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS blogs (
                    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
                    author_id    BIGINT NOT NULL,
                    title        VARCHAR(255) NOT NULL,
                    summary      TEXT,
                    content_md   MEDIUMTEXT NOT NULL,
                    status       VARCHAR(20) NOT NULL DEFAULT 'draft',
                    view_count   INT NOT NULL DEFAULT 0,
                    tags         VARCHAR(500),
                    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP,
                    updated_at   DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    published_at DATETIME NULL,
                    INDEX idx_blogs_author (author_id),
                    INDEX idx_blogs_status_published (status, published_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 博客评论表（blog_comments）：任意登录用户可对博客发表评论
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS blog_comments (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
                    blog_id    BIGINT NOT NULL,
                    author_id  BIGINT NOT NULL,
                    content    TEXT NOT NULL,
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    INDEX idx_blog_comments_blog (blog_id),
                    INDEX idx_blog_comments_author (author_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // AI 大模型会话表（ai_chat_session）：登录用户的会话与用户绑定，重启不丢
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS ai_chat_session (
                    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
                    session_id        VARCHAR(64) NOT NULL,
                    user_id           BIGINT NOT NULL,
                    username          VARCHAR(100),
                    title             VARCHAR(255),
                    message_count     INT NOT NULL DEFAULT 0,
                    prompt_tokens     INT NOT NULL DEFAULT 0,
                    completion_tokens INT NOT NULL DEFAULT 0,
                    created_at        DATETIME DEFAULT CURRENT_TIMESTAMP,
                    updated_at        DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    UNIQUE KEY uk_ai_chat_session_user_sid (user_id, session_id),
                    INDEX idx_ai_chat_session_sid (session_id),
                    INDEX idx_ai_chat_session_user (user_id, updated_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // AI 大模型消息表（ai_chat_message）：每轮问答各存一条，模型名对外统一「YYL 模型」
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS ai_chat_message (
                    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
                    session_id        VARCHAR(64) NOT NULL,
                    user_id           BIGINT NOT NULL,
                    role              VARCHAR(16) NOT NULL,
                    content           MEDIUMTEXT,
                    attachments       VARCHAR(500),
                    agent_name        VARCHAR(64),
                    model_name        VARCHAR(64),
                    model_real        VARCHAR(128),
                    prompt_tokens     INT NULL,
                    completion_tokens INT NULL,
                    paused            INT NOT NULL DEFAULT 0,
                    created_at        DATETIME DEFAULT CURRENT_TIMESTAMP,
                    INDEX idx_ai_chat_message_session (session_id, id),
                    INDEX idx_ai_chat_message_user (user_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 办公自动化 - 公告通知表 oa_announcements
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS oa_announcements (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
                    title           VARCHAR(255) NOT NULL,
                    content         LONGTEXT NOT NULL,
                    type            VARCHAR(20) NOT NULL DEFAULT 'normal',
                    publisher_id    BIGINT NOT NULL,
                    is_top          INT NOT NULL DEFAULT 0,
                    start_time      DATETIME NULL,
                    end_time        DATETIME NULL,
                    view_count      INT NOT NULL DEFAULT 0,
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 办公自动化 - 请假申请表 oa_leave_requests
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS oa_leave_requests (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
                    applicant_id    BIGINT NOT NULL,
                    leave_type      VARCHAR(20) NOT NULL,
                    start_time      DATETIME NOT NULL,
                    end_time        DATETIME NOT NULL,
                    days            DOUBLE NOT NULL,
                    reason          LONGTEXT NOT NULL,
                    status          VARCHAR(20) NOT NULL DEFAULT 'pending',
                    approver_id     BIGINT NULL,
                    approve_time    DATETIME NULL,
                    approval_comment LONGTEXT NULL,
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 办公自动化 - 考勤记录表 oa_attendance
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS oa_attendance (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
                    user_id         BIGINT NOT NULL,
                    date            DATETIME NOT NULL,
                    clock_in_time   DATETIME NULL,
                    clock_out_time  DATETIME NULL,
                    clock_in_location VARCHAR(255) NULL,
                    clock_out_location VARCHAR(255) NULL,
                    is_late         INT NOT NULL DEFAULT 0,
                    late_minutes    INT NOT NULL DEFAULT 0,
                    is_early_leave  INT NOT NULL DEFAULT 0,
                    early_leave_minutes INT NOT NULL DEFAULT 0,
                    is_absent       INT NOT NULL DEFAULT 0,
                    remark          LONGTEXT NULL,
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 制造执行系统 - 生产计划表 mes_production_plans
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS mes_production_plans (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
                    plan_code       VARCHAR(100) NOT NULL,
                    product_id      VARCHAR(100) NOT NULL,
                    product_name    VARCHAR(255) NOT NULL,
                    start_date      DATETIME NOT NULL,
                    end_date        DATETIME NOT NULL,
                    planned_quantity INT NOT NULL,
                    actual_quantity INT NOT NULL DEFAULT 0,
                    status          VARCHAR(20) NOT NULL DEFAULT 'draft',
                    planner_id      BIGINT NOT NULL,
                    approver_id     BIGINT NULL,
                    remark          LONGTEXT NULL,
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 制造执行系统 - 工单表 mes_work_orders
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS mes_work_orders (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
                    work_order_code VARCHAR(100) NOT NULL,
                    plan_id         BIGINT NOT NULL,
                    product_id      VARCHAR(100) NOT NULL,
                    product_name    VARCHAR(255) NOT NULL,
                    process_id      VARCHAR(100) NOT NULL,
                    process_name    VARCHAR(255) NOT NULL,
                    planned_start_time DATETIME NOT NULL,
                    planned_end_time  DATETIME NOT NULL,
                    actual_start_time DATETIME NULL,
                    actual_end_time   DATETIME NULL,
                    planned_quantity  INT NOT NULL,
                    actual_quantity   INT NOT NULL DEFAULT 0,
                    defect_quantity   INT NOT NULL DEFAULT 0,
                    status            VARCHAR(20) NOT NULL DEFAULT 'pending',
                    work_center       VARCHAR(255) NULL,
                    assignee_id       BIGINT NULL,
                    remark            LONGTEXT NULL,
                    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        // 制造执行系统 - 质量检验记录表 mes_quality_inspections
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS mes_quality_inspections (
                    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
                    inspection_batch_no VARCHAR(100) NOT NULL,
                    work_order_id       BIGINT NOT NULL,
                    product_id          VARCHAR(100) NOT NULL,
                    inspection_item     VARCHAR(255) NOT NULL,
                    inspection_standard VARCHAR(255) NOT NULL,
                    inspection_quantity INT NOT NULL,
                    qualified_quantity  INT NOT NULL DEFAULT 0,
                    unqualified_quantity INT NOT NULL DEFAULT 0,
                    result              VARCHAR(20) NOT NULL DEFAULT 'pass',
                    inspector_id        BIGINT NOT NULL,
                    inspection_date     DATETIME NOT NULL,
                    defect_description  LONGTEXT NULL,
                    handling_advice     LONGTEXT NULL,
                    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
    }

    /** 兼容旧库：users 表无 role 列则补列（对应 PRAGMA table_info 检查）。 */
    private void ensureRoleColumn() {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'users'
                  AND COLUMN_NAME = 'role'
                """, Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.execute(
                    "ALTER TABLE users ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'user'");
            log.info("已为 users 表补充 role 列");
        }
    }

    /**
     * 兼容旧库：users 表无 password_version 列则补列（默认 0）。 用于让"修改密码后旧 JWT 失效"功能平滑上线。
     */
    private void ensurePasswordVersionColumn() {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'users'
                  AND COLUMN_NAME = 'password_version'
                """, Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.execute(
                    "ALTER TABLE users ADD COLUMN password_version INT NOT NULL DEFAULT 0");
            // 老用户历史密码都没"变更过"，显式置 0 以匹配未来新签发的 token claim
            jdbcTemplate.execute(
                    "UPDATE users SET password_version = 0 WHERE password_version IS NULL");
            log.info("已为 users 表补充 password_version 列");
        }
    }

    /** 迁移规格 15.2：给 bots.token 加唯一索引，保证 upsert 幂等。 */
    private void ensureBotsTokenUniqueIndex() {
        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'bots'
                  AND INDEX_NAME = 'uk_bots_token'
                """, Integer.class);
        if (count == null || count == 0) {
            jdbcTemplate.execute("ALTER TABLE bots ADD UNIQUE KEY uk_bots_token (token(255))");
            log.info("已为 bots.token 创建唯一索引");
        }
    }

    /** 种子数据：users 表为空时插入默认管理员 xiaoyang / admin。 */
    private void seedAdmin() {
        Integer total = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        if (total != null && total == 0) {
            jdbcTemplate.update(
                    "INSERT INTO users(username, password, role) VALUES (?, ?, 'admin12345')",
                    "xiaoyang", passwordEncoder.encode("admin12345"));
            log.info("已插入默认管理员 xiaoyang");
        }
    }
}
