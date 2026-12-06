package com.yangyun.llmai.common.db;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 数据库 Schema 初始化（对应 Go internal/database/database.go）。
 *
 * <p>启动时同步执行：幂等建表 → 兼容旧库补 role 列 → bots.token 唯一索引 → 种子数据（默认管理员 xiaoyang/admin）。在 Web
 * 容器接受请求前完成，消除竞态。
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
      ensureLeaveProcessInstanceColumn();
      seedAdmin();
      log.info("数据库 Schema 初始化完成");
    } catch (Exception e) {
      log.error("数据库初始化失败，应用退出", e);
      throw new IllegalStateException("数据库初始化失败：" + e.getMessage(), e);
    }
  }

  /**
   * 旧库补列：oa_leave_requests.process_instance_id（请假单关联流程实例）。
   *
   * <p>MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，先查 information_schema 再决定是否执行 DDL。
   */
  private void ensureLeaveProcessInstanceColumn() {
    Integer exists =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*) FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = 'oa_leave_requests'
              AND COLUMN_NAME = 'process_instance_id'
            """,
            Integer.class);
    if (exists != null && exists > 0) {
      return;
    }
    jdbcTemplate.execute(
        "ALTER TABLE oa_leave_requests ADD COLUMN process_instance_id VARCHAR(64) NULL"
            + " COMMENT '关联的 Flowable 流程实例ID' AFTER status");
    jdbcTemplate.execute(
        "ALTER TABLE oa_leave_requests ADD INDEX idx_leave_requests_process_instance"
            + " (process_instance_id)");
    log.info("旧库升级：oa_leave_requests 已补 process_instance_id 列与索引");
  }

  private void createTables() {
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS t_users (
                    user_id       BIGINT PRIMARY KEY COMMENT '用户唯一标识',
                    username      VARCHAR(100) COMMENT '用户名',
                    chat_id       BIGINT COMMENT '聊天ID（Telegram/微信等）',
                    token         TEXT COMMENT '访问令牌',
                    first_message DATETIME NULL COMMENT '首次发送消息时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表（旧版）'
                """);
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS users (
                    id       BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    username VARCHAR(100) COMMENT '用户名',
                    password VARCHAR(100) COMMENT '密码（BCrypt加密）',
                    role     VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '角色：user/admin'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表'
                """);
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS bots (
                    id     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    token  TEXT COMMENT 'Bot令牌（Telegram Bot API Token）',
                    active INT NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0禁用'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Bot配置表'
                """);
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS user_message (
                    id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    token        TEXT COMMENT 'Bot令牌',
                    user_id      BIGINT NOT NULL COMMENT '用户ID',
                    message_id   BIGINT NOT NULL COMMENT '消息ID（Telegram消息ID）',
                    video_id     BIGINT NULL COMMENT '关联视频ID',
                    file_name    TEXT COMMENT '文件名',
                    message_type VARCHAR(32) COMMENT '消息类型：text/image/video/file',
                    content      TEXT COMMENT '消息内容',
                    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户消息记录表'
                """);
    // 日志预留表（当前仅建表未使用，保留占位）
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS logs (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    bot_token  TEXT COMMENT 'Bot令牌',
                    type       VARCHAR(50) COMMENT '日志类型',
                    content    TEXT COMMENT '日志内容',
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统日志表（预留）'
                """);
    // 博客文章表（blogs）：用户可发布、编辑、删除自己的文章
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS blogs (
                    id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    author_id    BIGINT NOT NULL COMMENT '作者用户ID',
                    title        VARCHAR(255) NOT NULL COMMENT '文章标题',
                    summary      TEXT COMMENT '文章摘要',
                    content_md   MEDIUMTEXT NOT NULL COMMENT '文章内容（Markdown格式）',
                    status       VARCHAR(20) NOT NULL DEFAULT 'draft' COMMENT '状态：draft/published',
                    view_count   INT NOT NULL DEFAULT 0 COMMENT '阅读量',
                    tags         VARCHAR(500) COMMENT '标签（逗号分隔）',
                    created_at   DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at   DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                    published_at DATETIME NULL COMMENT '发布时间',
                    INDEX idx_blogs_author (author_id),
                    INDEX idx_blogs_status_published (status, published_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客文章表'
                """);
    // 博客评论表（blog_comments）：任意登录用户可对博客发表评论
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS blog_comments (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    blog_id    BIGINT NOT NULL COMMENT '关联博客文章ID',
                    author_id  BIGINT NOT NULL COMMENT '评论者用户ID',
                    content    TEXT NOT NULL COMMENT '评论内容',
                    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    INDEX idx_blog_comments_blog (blog_id),
                    INDEX idx_blog_comments_author (author_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客评论表'
                """);
    // AI 大模型会话表（ai_chat_session）：登录用户的会话与用户绑定，重启不丢
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS ai_chat_session (
                    id                BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    session_id        VARCHAR(64) NOT NULL COMMENT '会话唯一标识',
                    user_id           BIGINT NOT NULL COMMENT '用户ID',
                    username          VARCHAR(100) COMMENT '用户名快照',
                    title             VARCHAR(255) COMMENT '会话标题',
                    message_count     INT NOT NULL DEFAULT 0 COMMENT '消息数量',
                    prompt_tokens     INT NOT NULL DEFAULT 0 COMMENT 'Prompt消耗Token数',
                    completion_tokens INT NOT NULL DEFAULT 0 COMMENT 'Completion消耗Token数',
                    created_at        DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at        DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                    UNIQUE KEY uk_ai_chat_session_user_sid (user_id, session_id),
                    INDEX idx_ai_chat_session_sid (session_id),
                    INDEX idx_ai_chat_session_user (user_id, updated_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI会话表'
                """);
    // AI 大模型消息表（ai_chat_message）：每轮问答各存一条，模型名对外统一「YYL 模型」
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS ai_chat_message (
                    id                BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    session_id        VARCHAR(64) NOT NULL COMMENT '关联会话ID',
                    user_id           BIGINT NOT NULL COMMENT '用户ID',
                    role              VARCHAR(16) NOT NULL COMMENT '角色：system/user/assistant',
                    content           MEDIUMTEXT COMMENT '消息内容',
                    attachments       VARCHAR(500) COMMENT '附件URL（逗号分隔）',
                    agent_name        VARCHAR(64) COMMENT 'Agent名称',
                    model_name        VARCHAR(64) COMMENT '模型名称（对外展示）',
                    model_real        VARCHAR(128) COMMENT '实际模型标识',
                    prompt_tokens     INT NULL COMMENT 'Prompt消耗Token数',
                    completion_tokens INT NULL COMMENT 'Completion消耗Token数',
                    paused            INT NOT NULL DEFAULT 0 COMMENT '是否已暂停：1是 0否',
                    created_at        DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    INDEX idx_ai_chat_message_session (session_id, id),
                    INDEX idx_ai_chat_message_user (user_id, id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI消息表'
                """);
    // 办公自动化 - 公告通知表 oa_announcements
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS oa_announcements (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    title           VARCHAR(255) NOT NULL COMMENT '公告标题',
                    content         LONGTEXT NOT NULL COMMENT '公告内容',
                    type            VARCHAR(20) NOT NULL DEFAULT 'normal' COMMENT '类型：normal/urgent',
                    publisher_id    BIGINT NOT NULL COMMENT '发布人用户ID',
                    is_top          INT NOT NULL DEFAULT 0 COMMENT '是否置顶：1是 0否',
                    start_time      DATETIME NULL COMMENT '生效开始时间',
                    end_time        DATETIME NULL COMMENT '生效结束时间',
                    view_count      INT NOT NULL DEFAULT 0 COMMENT '浏览次数',
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA公告通知表'
                """);
    // 办公自动化 - 请假申请表 oa_leave_requests
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS oa_leave_requests (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    applicant_id    BIGINT NOT NULL COMMENT '申请人用户ID',
                    leave_type      VARCHAR(20) NOT NULL COMMENT '请假类型：sick/personal/vacation',
                    start_time      DATETIME NOT NULL COMMENT '开始时间',
                    end_time        DATETIME NOT NULL COMMENT '结束时间',
                    days            DOUBLE NOT NULL COMMENT '请假天数',
                    reason          LONGTEXT NOT NULL COMMENT '请假原因',
                    status          VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/approved/rejected/cancelled',
                    process_instance_id VARCHAR(64) NULL COMMENT '关联的 Flowable 流程实例ID',
                    approver_id     BIGINT NULL COMMENT '审批人用户ID',
                    approve_time    DATETIME NULL COMMENT '审批时间',
                    approval_comment LONGTEXT NULL COMMENT '审批意见',
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA请假申请表'
                """);
    // 办公自动化 - 考勤记录表 oa_attendance
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS oa_attendance (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    user_id         BIGINT NOT NULL COMMENT '员工用户ID',
                    date            DATETIME NOT NULL COMMENT '考勤日期',
                    clock_in_time   DATETIME NULL COMMENT '签到时间',
                    clock_out_time  DATETIME NULL COMMENT '签退时间',
                    clock_in_location VARCHAR(255) NULL COMMENT '签到地点',
                    clock_out_location VARCHAR(255) NULL COMMENT '签退地点',
                    is_late         INT NOT NULL DEFAULT 0 COMMENT '是否迟到：1是 0否',
                    late_minutes    INT NOT NULL DEFAULT 0 COMMENT '迟到分钟数',
                    is_early_leave  INT NOT NULL DEFAULT 0 COMMENT '是否早退：1是 0否',
                    early_leave_minutes INT NOT NULL DEFAULT 0 COMMENT '早退分钟数',
                    is_absent       INT NOT NULL DEFAULT 0 COMMENT '是否缺勤：1是 0否',
                    remark          LONGTEXT NULL COMMENT '备注',
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA考勤记录表'
                """);
    // 制造执行系统 - 生产计划表 mes_production_plans
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS mes_production_plans (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    plan_code       VARCHAR(100) NOT NULL COMMENT '计划编号',
                    product_id      VARCHAR(100) NOT NULL COMMENT '产品ID',
                    product_name    VARCHAR(255) NOT NULL COMMENT '产品名称',
                    start_date      DATETIME NOT NULL COMMENT '计划开始日期',
                    end_date        DATETIME NOT NULL COMMENT '计划结束日期',
                    planned_quantity INT NOT NULL COMMENT '计划产量',
                    actual_quantity INT NOT NULL DEFAULT 0 COMMENT '实际产量',
                    status          VARCHAR(20) NOT NULL DEFAULT 'draft' COMMENT '状态：draft/approved/completed',
                    planner_id      BIGINT NOT NULL COMMENT '计划员用户ID',
                    approver_id     BIGINT NULL COMMENT '审批人用户ID',
                    remark          LONGTEXT NULL COMMENT '备注',
                    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES生产计划表'
                """);
    // 制造执行系统 - 工单表 mes_work_orders
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS mes_work_orders (
                    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    work_order_code VARCHAR(100) NOT NULL COMMENT '工单编号',
                    plan_id         BIGINT NOT NULL COMMENT '关联生产计划ID',
                    product_id      VARCHAR(100) NOT NULL COMMENT '产品ID',
                    product_name    VARCHAR(255) NOT NULL COMMENT '产品名称',
                    process_id      VARCHAR(100) NOT NULL COMMENT '工序ID',
                    process_name    VARCHAR(255) NOT NULL COMMENT '工序名称',
                    planned_start_time DATETIME NOT NULL COMMENT '计划开始时间',
                    planned_end_time  DATETIME NOT NULL COMMENT '计划结束时间',
                    actual_start_time DATETIME NULL COMMENT '实际开始时间',
                    actual_end_time   DATETIME NULL COMMENT '实际结束时间',
                    planned_quantity  INT NOT NULL COMMENT '计划数量',
                    actual_quantity   INT NOT NULL DEFAULT 0 COMMENT '实际数量',
                    defect_quantity   INT NOT NULL DEFAULT 0 COMMENT '不良品数量',
                    status            VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/running/completed',
                    work_center       VARCHAR(255) NULL COMMENT '工作中心',
                    assignee_id       BIGINT NULL COMMENT '负责人用户ID',
                    remark            LONGTEXT NULL COMMENT '备注',
                    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES工单表'
                """);
    // 制造执行系统 - 质量检验记录表 mes_quality_inspections
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS mes_quality_inspections (
                    id                  BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    inspection_batch_no VARCHAR(100) NOT NULL COMMENT '检验批次号',
                    work_order_id       BIGINT NOT NULL COMMENT '关联工单ID',
                    product_id          VARCHAR(100) NOT NULL COMMENT '产品ID',
                    inspection_item     VARCHAR(255) NOT NULL COMMENT '检验项目',
                    inspection_standard VARCHAR(255) NOT NULL COMMENT '检验标准',
                    inspection_quantity INT NOT NULL COMMENT '检验数量',
                    qualified_quantity  INT NOT NULL DEFAULT 0 COMMENT '合格数量',
                    unqualified_quantity INT NOT NULL DEFAULT 0 COMMENT '不合格数量',
                    result              VARCHAR(20) NOT NULL DEFAULT 'pass' COMMENT '检验结果：pass/fail',
                    inspector_id        BIGINT NOT NULL COMMENT '检验员用户ID',
                    inspection_date     DATETIME NOT NULL COMMENT '检验日期',
                    defect_description  LONGTEXT NULL COMMENT '缺陷描述',
                    handling_advice     LONGTEXT NULL COMMENT '处理建议',
                    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES质量检验记录表'
                """);
    // 角色权限管理 - 角色分组表 rbac_role_group
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS rbac_role_group (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    code       VARCHAR(50) NOT NULL COMMENT '分组编码（唯一）',
                    name       VARCHAR(100) NOT NULL COMMENT '分组名称',
                    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序号，越小越靠前',
                    remark     VARCHAR(500) NULL COMMENT '备注',
                    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                    UNIQUE KEY uk_rbac_role_group_code (code)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色分组表'
                """);
    // 角色权限管理 - 角色表 rbac_role
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS rbac_role (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    code       VARCHAR(50) NOT NULL COMMENT '角色编码（唯一）',
                    name       VARCHAR(100) NOT NULL COMMENT '角色名称',
                    group_id   BIGINT NULL COMMENT '所属角色分组ID（rbac_role_group.id）',
                    builtin    INT NOT NULL DEFAULT 0 COMMENT '是否内置角色：1内置(不可删) 0自定义',
                    remark     VARCHAR(500) NULL COMMENT '备注',
                    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                    UNIQUE KEY uk_rbac_role_code (code),
                    INDEX idx_rbac_role_group (group_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色表'
                """);
    // 角色权限管理 - 用户-角色关联表 rbac_user_role
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS rbac_user_role (
                    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    user_id    BIGINT NOT NULL COMMENT '用户ID（users.id）',
                    role_id    BIGINT NOT NULL COMMENT '角色ID（rbac_role.id）',
                    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    UNIQUE KEY uk_rbac_user_role (user_id, role_id),
                    INDEX idx_rbac_user_role_role (role_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关联表'
                """);
    // 角色权限管理 - API 权限点表 rbac_api_permission
    jdbcTemplate.execute(
        """
                CREATE TABLE IF NOT EXISTS rbac_api_permission (
                    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
                    method        VARCHAR(16) NOT NULL DEFAULT 'ALL' COMMENT 'HTTP方法：GET/POST/PUT/DELETE/PATCH/ALL',
                    path          VARCHAR(255) NOT NULL COMMENT '路径模板（Ant风格，如 /api/mes/work-orders/**）',
                    allowed_roles VARCHAR(500) NOT NULL DEFAULT '' COMMENT '允许角色编码集合（逗号分隔，空=任意登录用户）',
                    description   VARCHAR(500) NULL COMMENT '权限描述',
                    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                    INDEX idx_rbac_api_perm_method_path (method, path)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='API权限点表'
                """);
    seedRbacRoles();
  }

  /** 种子角色：admin（超管）/ user（普通用户），幂等 INSERT IGNORE。 */
  private void seedRbacRoles() {
    jdbcTemplate.execute(
        """
                INSERT IGNORE INTO rbac_role_group (code, name, sort_order)
                VALUES ('platform', '平台管理组', 1)
                """);
    jdbcTemplate.execute(
        """
                INSERT IGNORE INTO rbac_role (code, name, builtin)
                VALUES ('admin', '管理员', 1)
                """);
    jdbcTemplate.execute(
        """
                INSERT IGNORE INTO rbac_role (code, name, builtin)
                VALUES ('user', '普通用户', 1)
                """);
  }

  /** 兼容旧库：users 表无 role 列则补列（对应 PRAGMA table_info 检查）。 */
  private void ensureRoleColumn() {
    Integer count =
        jdbcTemplate.queryForObject(
            """
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'users'
                  AND COLUMN_NAME = 'role'
                """,
            Integer.class);
    if (count == null || count == 0) {
      jdbcTemplate.execute("ALTER TABLE users ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'user'");
      log.info("已为 users 表补充 role 列");
    }
  }

  /** 兼容旧库：users 表无 password_version 列则补列（默认 0）。 用于让"修改密码后旧 JWT 失效"功能平滑上线。 */
  private void ensurePasswordVersionColumn() {
    Integer count =
        jdbcTemplate.queryForObject(
            """
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'users'
                  AND COLUMN_NAME = 'password_version'
                """,
            Integer.class);
    if (count == null || count == 0) {
      jdbcTemplate.execute("ALTER TABLE users ADD COLUMN password_version INT NOT NULL DEFAULT 0");
      // 老用户历史密码都没"变更过"，显式置 0 以匹配未来新签发的 token claim
      jdbcTemplate.execute("UPDATE users SET password_version = 0 WHERE password_version IS NULL");
      log.info("已为 users 表补充 password_version 列");
    }
  }

  /** 迁移规格 15.2：给 bots.token 加唯一索引，保证 upsert 幂等。 */
  private void ensureBotsTokenUniqueIndex() {
    Integer count =
        jdbcTemplate.queryForObject(
            """
                SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'bots'
                  AND INDEX_NAME = 'uk_bots_token'
                """,
            Integer.class);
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
          "INSERT INTO users(username, password, role) VALUES (?, ?, ?)",
          "xiaoyang",
          passwordEncoder.encode("admin12345"),
          "admin");
      log.info("已插入默认管理员 xiaoyang");
    }
  }
}
