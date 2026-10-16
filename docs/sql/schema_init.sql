-- ============================================================================
-- 数据库 Schema 初始化脚本
-- 生成时间: 2025-07-20
-- 说明: 本脚本用于初始化 llmai 项目的数据库结构，包含建表、补列、补索引、种子数据
-- ============================================================================

-- 1. 用户表（旧版，兼容用）
CREATE TABLE IF NOT EXISTS t_users (
    user_id       BIGINT PRIMARY KEY COMMENT '用户唯一标识',
    username      VARCHAR(100) COMMENT '用户名',
    chat_id       BIGINT COMMENT '聊天ID（Telegram/微信等）',
    token         TEXT COMMENT '访问令牌',
    first_message DATETIME NULL COMMENT '首次发送消息时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表（旧版）';

-- 2. 用户表（新版）
CREATE TABLE IF NOT EXISTS users (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    username VARCHAR(100) COMMENT '用户名',
    password VARCHAR(100) COMMENT '密码（BCrypt加密）',
    role     VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '角色：user/admin'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- 3. Bot配置表
CREATE TABLE IF NOT EXISTS bots (
    id     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    token  TEXT COMMENT 'Bot令牌（Telegram Bot API Token）',
    active INT NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0禁用'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Bot配置表';

-- 4. 用户消息记录表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户消息记录表';

-- 5. 系统日志表（预留）
CREATE TABLE IF NOT EXISTS logs (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    bot_token  TEXT COMMENT 'Bot令牌',
    type       VARCHAR(50) COMMENT '日志类型',
    content    TEXT COMMENT '日志内容',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统日志表（预留）';

-- 6. 博客文章表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客文章表';

-- 7. 博客评论表
CREATE TABLE IF NOT EXISTS blog_comments (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    blog_id    BIGINT NOT NULL COMMENT '关联博客文章ID',
    author_id  BIGINT NOT NULL COMMENT '评论者用户ID',
    content    TEXT NOT NULL COMMENT '评论内容',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_blog_comments_blog (blog_id),
    INDEX idx_blog_comments_author (author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客评论表';

-- 8. AI会话表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI会话表';

-- 9. AI消息表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI消息表';

-- 10. OA公告通知表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA公告通知表';

-- 11. OA请假申请表
CREATE TABLE IF NOT EXISTS oa_leave_requests (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    applicant_id    BIGINT NOT NULL COMMENT '申请人用户ID',
    leave_type      VARCHAR(20) NOT NULL COMMENT '请假类型：sick/personal/vacation',
    start_time      DATETIME NOT NULL COMMENT '开始时间',
    end_time        DATETIME NOT NULL COMMENT '结束时间',
    days            DOUBLE NOT NULL COMMENT '请假天数',
    reason          LONGTEXT NOT NULL COMMENT '请假原因',
    status          VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/approved/rejected',
    approver_id     BIGINT NULL COMMENT '审批人用户ID',
    approve_time    DATETIME NULL COMMENT '审批时间',
    approval_comment LONGTEXT NULL COMMENT '审批意见',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA请假申请表';

-- 12. OA考勤记录表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA考勤记录表';

-- 13. MES生产计划表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES生产计划表';

-- 14. MES工单表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES工单表';

-- 15. MES质量检验记录表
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES质量检验记录表';

-- ============================================================================
-- 兼容旧库：补充缺失的列和索引
-- ============================================================================

-- 为 users 表补充 role 列（如果不存在）
ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '角色：user/admin';

-- 为 users 表补充 password_version 列（如果不存在）
ALTER TABLE users ADD COLUMN IF NOT EXISTS password_version INT NOT NULL DEFAULT 0 COMMENT '密码版本，用于JWT失效控制';

-- 为老用户显式设置 password_version = 0
UPDATE users SET password_version = 0 WHERE password_version IS NULL;

-- 为 bots.token 添加唯一索引（如果不存在）
ALTER TABLE bots ADD UNIQUE INDEX IF NOT EXISTS uk_bots_token (token(255));

-- ============================================================================
-- 种子数据：插入默认管理员账号（仅当 users 表为空时执行）
-- ============================================================================
-- 注意：密码为 BCrypt 加密后的 admin12345
-- BCrypt hash: $2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7PtEdMOSG6slGfZ5T6GMDIC
INSERT INTO users (username, password, role) 
SELECT 'xiaoyang', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7PtEdMOSG6slGfZ5T6GMDIC', 'admin12345'
FROM dual
WHERE NOT EXISTS (SELECT 1 FROM users LIMIT 1);
