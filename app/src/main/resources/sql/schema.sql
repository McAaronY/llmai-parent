-- ============================================================
-- llmai-app 数据库建表脚本（MySQL / TiDB）
--
-- 由 llmai-common 的 SchemaInitializer 迁移而来，Spring Boot 启动时
-- 通过 spring.sql.init.schema-locations 自动执行，幂等可重复运行。
--
-- 全部语句使用 IF NOT EXISTS：已存在的表不会被修改，也不会报错。
-- 因此本脚本只负责「建库时把表建出来」，不负责结构演进；
-- 给已上线的库加列 / 加索引见同目录 migrations/ 下的脚本，需手工执行一次。
-- ============================================================

-- ---------- 第 1/15 张表 ----------
CREATE TABLE IF NOT EXISTS t_users (
    user_id       BIGINT PRIMARY KEY COMMENT '用户唯一标识',
    username      VARCHAR(100) COMMENT '用户名',
    chat_id       BIGINT COMMENT '聊天ID（Telegram/微信等）',
    token         TEXT COMMENT '访问令牌',
    first_message DATETIME NULL COMMENT '首次发送消息时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表（旧版）';

-- ---------- 第 2/15 张表 ----------
CREATE TABLE IF NOT EXISTS users (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    username         VARCHAR(100) COMMENT '用户名',
    password         VARCHAR(100) COMMENT '密码（BCrypt加密）',
    role             VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '角色：user/admin',
    status           VARCHAR(20) NOT NULL DEFAULT 'enabled' COMMENT '账号状态：enabled启用/disabled禁用/deleted已删除',
    password_version INT NOT NULL DEFAULT 0 COMMENT '密码版本号（修改密码自增，使旧 JWT 失效）',
    UNIQUE KEY uk_users_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- ---------- 第 3/15 张表 ----------
CREATE TABLE IF NOT EXISTS bots (
    id     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    token  TEXT COMMENT 'Bot令牌（Telegram Bot API Token）',
    active INT NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0禁用'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Bot配置表';

-- ---------- 第 4/15 张表 ----------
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

-- ---------- 第 5/15 张表 ----------
CREATE TABLE IF NOT EXISTS logs (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    bot_token  TEXT COMMENT 'Bot令牌',
    type       VARCHAR(50) COMMENT '日志类型',
    content    TEXT COMMENT '日志内容',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统日志表（预留）';

-- ---------- 第 6/15 张表 ----------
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

-- ---------- 第 7/15 张表 ----------
CREATE TABLE IF NOT EXISTS blog_comments (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    blog_id    BIGINT NOT NULL COMMENT '关联博客文章ID',
    author_id  BIGINT NOT NULL COMMENT '评论者用户ID',
    content    TEXT NOT NULL COMMENT '评论内容',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_blog_comments_blog (blog_id),
    INDEX idx_blog_comments_author (author_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客评论表';

-- ---------- 第 8/15 张表 ----------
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

-- ---------- 第 9/15 张表 ----------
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

-- ---------- 第 10/15 张表 ----------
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

-- ---------- 第 11/15 张表 ----------
CREATE TABLE IF NOT EXISTS oa_leave_requests (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    applicant_id    BIGINT NOT NULL COMMENT '申请人用户ID',
    leave_type      VARCHAR(20) NOT NULL COMMENT '请假类型：sick/personal/vacation',
    start_time      DATETIME NOT NULL COMMENT '开始时间',
    end_time        DATETIME NOT NULL COMMENT '结束时间',
    days            DOUBLE NOT NULL COMMENT '请假天数',
    reason          LONGTEXT NOT NULL COMMENT '请假原因',
    status          VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/approved/rejected',
    process_instance_id VARCHAR(64) NULL COMMENT '关联的 Flowable 流程实例ID',
    approver_id     BIGINT NULL COMMENT '审批人用户ID',
    approve_time    DATETIME NULL COMMENT '审批时间',
    approval_comment LONGTEXT NULL COMMENT '审批意见',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_leave_requests_process_instance (process_instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='OA请假申请表';

-- ---------- 第 12/15 张表 ----------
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

-- ---------- 第 13/15 张表 ----------
CREATE TABLE IF NOT EXISTS mes_production_plans (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    plan_code       VARCHAR(100) NOT NULL COMMENT '计划编号',
    product_id      VARCHAR(100) NOT NULL COMMENT '产品ID',
    product_name    VARCHAR(255) NOT NULL COMMENT '产品名称',
    start_date      DATETIME NOT NULL COMMENT '计划开始日期',
    end_date        DATETIME NOT NULL COMMENT '计划结束日期',
    planned_quantity INT NOT NULL COMMENT '计划产量',
    actual_quantity INT NOT NULL DEFAULT 0 COMMENT '实际产量',
    status          VARCHAR(20) NOT NULL DEFAULT 'draft' COMMENT '状态：draft/approved/in_progress/completed/cancelled',
    planner_id      BIGINT NOT NULL COMMENT '计划员用户ID',
    approver_id     BIGINT NULL COMMENT '审批人用户ID',
    remark          LONGTEXT NULL COMMENT '备注',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_mes_plan_code (plan_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES生产计划表';

-- ---------- 第 14/15 张表 ----------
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
    status            VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '状态：pending/released/in_progress/paused/completed/cancelled',
    work_center       VARCHAR(255) NULL COMMENT '工作中心',
    assignee_id       BIGINT NULL COMMENT '负责人用户ID',
    remark            LONGTEXT NULL COMMENT '备注',
    created_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_mes_work_order_code (work_order_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES工单表';

-- ---------- 第 15/15 张表 ----------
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
    result              VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '检验结果：pending/pass/fail/rework',
    inspector_id        BIGINT NOT NULL COMMENT '检验员用户ID',
    inspection_date     DATETIME NOT NULL COMMENT '检验日期',
    defect_description  LONGTEXT NULL COMMENT '缺陷描述',
    handling_advice     LONGTEXT NULL COMMENT '处理建议',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_mes_inspection_batch_no (inspection_batch_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES质量检验记录表';

-- ---------- 第 16/19 张表 ----------
CREATE TABLE IF NOT EXISTS rbac_role_group (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code       VARCHAR(50) NOT NULL COMMENT '分组编码（唯一）',
    name       VARCHAR(100) NOT NULL COMMENT '分组名称',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序号，越小越靠前',
    remark     VARCHAR(500) NULL COMMENT '备注',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_rbac_role_group_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色分组表';

-- ---------- 第 17/19 张表 ----------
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色表';

-- ---------- 第 18/19 张表 ----------
CREATE TABLE IF NOT EXISTS rbac_user_role (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    user_id    BIGINT NOT NULL COMMENT '用户ID（users.id）',
    role_id    BIGINT NOT NULL COMMENT '角色ID（rbac_role.id）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_rbac_user_role (user_id, role_id),
    INDEX idx_rbac_user_role_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关联表';

-- ---------- 第 19/19 张表 ----------
CREATE TABLE IF NOT EXISTS rbac_api_permission (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    method        VARCHAR(16) NOT NULL DEFAULT 'ALL' COMMENT 'HTTP方法：GET/POST/PUT/DELETE/PATCH/ALL',
    path          VARCHAR(255) NOT NULL COMMENT '路径模板（Ant风格，如 /api/mes/work-orders/**）',
    allowed_roles VARCHAR(500) NOT NULL DEFAULT '' COMMENT '允许角色编码集合（逗号分隔，空=任意登录用户）',
    description   VARCHAR(500) NULL COMMENT '权限描述',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_rbac_api_perm_method_path (method, path)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='API权限点表';

-- ---------- 内置角色种子数据（幂等：已存在则跳过） ----------
INSERT IGNORE INTO rbac_role_group (code, name, sort_order) VALUES ('platform', '平台管理组', 1);
INSERT IGNORE INTO rbac_role (code, name, builtin) VALUES ('admin', '管理员', 1);
INSERT IGNORE INTO rbac_role (code, name, builtin) VALUES ('user', '普通用户', 1);

-- ---------- 第 20/20 张表：流程节点配置（Flowable 工作流） ----------
CREATE TABLE IF NOT EXISTS flowable_node_configs (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    activity_id            VARCHAR(255) NOT NULL COMMENT 'BPMN节点ID',
    activity_name          VARCHAR(255) NULL COMMENT '节点名称快照',
    roles                  VARCHAR(500) NULL COMMENT '绑定角色编码（逗号分隔）',
    users                  VARCHAR(500) NULL COMMENT '绑定用户ID（逗号分隔）',
    event_start            INT NOT NULL DEFAULT 0 COMMENT '记录节点开始事件：1是 0否',
    event_result           INT NOT NULL DEFAULT 0 COMMENT '记录节点结果事件：1是 0否',
    reject_target          VARCHAR(255) NULL COMMENT '审批退回目标节点ID',
    multi_instance_type    VARCHAR(20) NOT NULL DEFAULT 'none' COMMENT '会签类型：none非会签/parallel并行会签/sequential串行会签',
    multi_instance_assignees VARCHAR(2000) NULL COMMENT '会签人用户ID（逗号分隔）',
    multi_instance_completion VARCHAR(20) NOT NULL DEFAULT 'all' COMMENT '会签完成条件：all全部通过/ratio按比例（不支持any）',
    multi_instance_ratio   INT NULL COMMENT '会签通过比例（%，1~100，仅ratio生效）',
    multi_instance_variable VARCHAR(64) NOT NULL DEFAULT 'assignee' COMMENT '会签人循环变量名',
    assignee_variable      VARCHAR(64) NULL COMMENT '办理人取自哪个流程变量',
    result_variable        VARCHAR(64) NULL COMMENT '审批结果变量名，空默认 approved',
    approver_variable      VARCHAR(64) NULL COMMENT '审批人变量名，空默认 approvedBy',
    candidate_departments  VARCHAR(500) NULL COMMENT '审批人部门ID（逗号分隔，部门内所有人可审）',
    candidate_roles        VARCHAR(500) NULL COMMENT '审批人角色编码（逗号分隔，角色内所有人可审）',
    candidate_users        VARCHAR(500) NULL COMMENT '审批人用户ID（逗号分隔，仅指定人可审）',
    countersign_departments VARCHAR(500) NULL COMMENT '会签人部门ID（逗号分隔）',
    countersign_roles      VARCHAR(500) NULL COMMENT '会签人角色编码（逗号分隔）',
    countersign_users      VARCHAR(500) NULL COMMENT '会签人用户ID（逗号分隔）',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_node_configs (process_definition_key, activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程节点配置表';

-- ---------- 流程业务绑定（流程级配置：变量名由前端画流程时决定，存库供代码读取） ----------
CREATE TABLE IF NOT EXISTS flowable_process_bindings (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key（BPMN process id）',
    business_type          VARCHAR(64) NOT NULL COMMENT '业务类型编码，对应 ProcessResultHandler 的注册键，如 oa_leave',
    business_id_variable   VARCHAR(64) NULL COMMENT '业务单据ID所在的流程变量名；为空则用流程实例 businessKey',
    status                 INT NOT NULL DEFAULT 1 COMMENT '状态：1启用 0停用',
    remark                 VARCHAR(500) NULL COMMENT '备注',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_process_bindings (process_definition_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程业务绑定表';

-- ---------- 第 21 张表：流程节点事件记录（Flowable 工作流） ----------
CREATE TABLE IF NOT EXISTS flowable_node_events (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_instance_id    VARCHAR(64) NOT NULL COMMENT '流程实例ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    activity_id            VARCHAR(255) NOT NULL COMMENT 'BPMN节点ID',
    activity_name          VARCHAR(255) NULL COMMENT '节点名称快照',
    event_type             VARCHAR(20) NOT NULL COMMENT '事件类型：start/complete/cancel',
    node_context           MEDIUMTEXT NULL COMMENT '节点内容（事件时刻流程变量JSON快照）',
    occurred_at            DATETIME NOT NULL COMMENT '事件发生时间',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_flowable_node_events_instance (process_instance_id, id),
    INDEX idx_flowable_node_events_def_key (process_definition_key, activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程节点事件记录表';

-- ---------- 第 22 张表：流程知会/抄送记录（Flowable 工作流） ----------
CREATE TABLE IF NOT EXISTS flowable_cc_records (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_instance_id    VARCHAR(64) NOT NULL COMMENT '流程实例ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    task_id                VARCHAR(64) NULL COMMENT '触发抄送的任务ID（发起时抄送为空）',
    activity_id            VARCHAR(255) NULL COMMENT '触发抄送的节点ID',
    sender_id              VARCHAR(64) NOT NULL COMMENT '抄送发起人用户ID',
    receiver_id            VARCHAR(64) NOT NULL COMMENT '抄送接收人用户ID',
    content                VARCHAR(2000) NULL COMMENT '抄送内容（说明/留言）',
    read_status            INT NOT NULL DEFAULT 0 COMMENT '阅读状态：1已读 0未读',
    read_at                DATETIME NULL COMMENT '阅读时间',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_cc_records (process_instance_id, task_id, receiver_id),
    INDEX idx_flowable_cc_records_receiver (receiver_id, read_status, id),
    INDEX idx_flowable_cc_records_instance (process_instance_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程知会/抄送记录表';
-- ---------- 第 23 张表：部门（组织架构） ----------
CREATE TABLE IF NOT EXISTS departments (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code        VARCHAR(50)  NOT NULL COMMENT '部门编码，全局唯一',
    name        VARCHAR(100) NOT NULL COMMENT '部门名称',
    parent_id   BIGINT       NULL COMMENT '上级部门ID，NULL表示顶级部门',
    leader_id   BIGINT       NULL COMMENT '部门负责人用户ID（审批流程的部门主管取此值）',
    path        VARCHAR(500) NOT NULL DEFAULT '/' COMMENT '层级路径 /1/5/9/，用于子树查询',
    level       INT          NOT NULL DEFAULT 1 COMMENT '层级深度，顶级为1',
    sort_order  INT          NOT NULL DEFAULT 0 COMMENT '排序号，数字越小越靠前',
    status      VARCHAR(20)  NOT NULL DEFAULT 'active' COMMENT '状态：active启用/disabled停用',
    remark      VARCHAR(500) NULL COMMENT '备注',
    deleted     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：1已删 0未删',
    created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_departments_code (code),
    INDEX idx_departments_parent (parent_id),
    INDEX idx_departments_leader (leader_id),
    INDEX idx_departments_path (path)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部门表';

-- ---------- 第 24 张表：部门成员（一人可属多部门） ----------
CREATE TABLE IF NOT EXISTS department_members (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    department_id BIGINT   NOT NULL COMMENT '部门ID',
    user_id       BIGINT   NOT NULL COMMENT '用户ID',
    is_manager    TINYINT  NOT NULL DEFAULT 0 COMMENT '是否管理岗：1是 0否',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_department_members (department_id, user_id),
    INDEX idx_department_members_user (user_id),
    INDEX idx_department_members_dept (department_id, is_manager)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部门成员表（一人可属多个部门）';


   CREATE TABLE IF NOT EXISTS mes_work_order_reports (
       id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
       work_order_id   BIGINT NOT NULL COMMENT '关联工单ID',
       operator_id     BIGINT NOT NULL COMMENT '操作员用户ID',
       reported_quantity INT NOT NULL COMMENT '报工数量',
       qualified_quantity INT NOT NULL DEFAULT 0 COMMENT '良品数量',
       defect_quantity   INT NOT NULL DEFAULT 0 COMMENT '不良品数量',
       reported_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '报工时间',
       remark          LONGTEXT NULL COMMENT '备注',
       INDEX idx_mes_work_order_reports_wo (work_order_id),
       INDEX idx_mes_work_order_reports_op (operator_id)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES工单报工流水表';

   CREATE TABLE IF NOT EXISTS mes_work_order_exceptions (
       id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
       work_order_id   BIGINT NOT NULL COMMENT '关联工单ID',
       reporter_id     BIGINT NOT NULL COMMENT '上报人用户ID',
       exception_type  VARCHAR(50) NOT NULL COMMENT '异常类型：machine/material/process/other',
       description     LONGTEXT NOT NULL COMMENT '异常描述',
       occurred_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发生时间',
       resolved_at     DATETIME NULL COMMENT '解决时间',
       resolution      LONGTEXT NULL COMMENT '处理结果',
       status          VARCHAR(20) NOT NULL DEFAULT 'open' COMMENT '状态：open/resolved/closed',
       INDEX idx_mes_wo_exceptions_wo (work_order_id)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MES工单异常记录表';

-- ---------- 文件上传记录表（对象存储/本地文件审计，对应迁移脚本 005_file_records.sql） ----------
CREATE TABLE IF NOT EXISTS file_records (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    object_key    VARCHAR(500) NOT NULL COMMENT '对象键（存储内相对路径，如 ai_image_files/img_xxx.png）',
    file_name     VARCHAR(255) NOT NULL COMMENT '原始文件名（用户视角，不含路径）',
    size          BIGINT NOT NULL DEFAULT 0 COMMENT '字节大小',
    content_type  VARCHAR(100) NULL COMMENT 'MIME 类型',
    bucket        VARCHAR(100) NOT NULL COMMENT '桶名（local 模式存 local）',
    source        VARCHAR(32) NOT NULL COMMENT '来源：ai_chat_upload/ai_image_generate/api_upload/legacy_local',
    uploader_id   BIGINT NOT NULL DEFAULT 0 COMMENT '上传人用户ID（未登录入口为 0）',
    uploader_name VARCHAR(100) NULL COMMENT '上传人用户名快照',
    status        VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/deleted',
    remark        VARCHAR(500) NULL COMMENT '备注（如会话 ID）',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_file_records_object_key (object_key),
    INDEX idx_file_records_source (source, created_at),
    INDEX idx_file_records_uploader (uploader_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件上传记录表（对象存储/本地文件审计）';

-- ---------- 用户资料扩展表（员工档案，对应迁移脚本 006_user_profiles.sql） ----------
CREATE TABLE IF NOT EXISTS user_profiles (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    user_id         BIGINT NOT NULL COMMENT '归属用户ID（users.id，一对一）',
    real_name       VARCHAR(50) NULL COMMENT '真实姓名',
    phone           VARCHAR(20) NULL COMMENT '手机号',
    email           VARCHAR(100) NULL COMMENT '邮箱',
    id_card         VARCHAR(255) NULL COMMENT '身份证号（AES 密文）',
    bank_card       VARCHAR(255) NULL COMMENT '银行卡号（AES 密文）',
    bank_name       VARCHAR(100) NULL COMMENT '开户行',
    position        VARCHAR(100) NULL COMMENT '职位',
    salary          DECIMAL(12,2) NULL COMMENT '工资（税前，元/月）',
    recruit_source  VARCHAR(20) NULL COMMENT '招聘来源：campus/social/referral/headhunter/internal/other',
    entry_date      DATE NULL COMMENT '入职日期',
    resume_markdown MEDIUMTEXT NULL COMMENT '简历正文（Markdown 文本）',
    resume_file_key VARCHAR(500) NULL COMMENT '简历文件对象键（对应 file_records.object_key）',
    ext1            VARCHAR(500) NULL COMMENT '扩展字段1（预留）',
    ext2            VARCHAR(500) NULL COMMENT '扩展字段2（预留）',
    ext3            VARCHAR(500) NULL COMMENT '扩展字段3（预留）',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted         TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    UNIQUE KEY uk_user_profiles_user_id (user_id),
    INDEX idx_user_profiles_position (position),
    INDEX idx_user_profiles_recruit_source (recruit_source),
    INDEX idx_user_profiles_phone (phone)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户资料扩展表（员工档案）';
-- ---------- 向量知识库表（对应迁移脚本 007_rag.sql） ----------
CREATE TABLE IF NOT EXISTS rag_knowledge_bases (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code            VARCHAR(64) NOT NULL COMMENT '业务唯一编码（Agent 的 rag-metadata.knowledge-bases 写它）',
    name            VARCHAR(128) NOT NULL COMMENT '展示名',
    description     VARCHAR(500) NOT NULL DEFAULT '' COMMENT '知识库说明',
    collection      VARCHAR(128) NOT NULL COMMENT 'Qdrant 集合名（服务端按前缀+code 生成）',
    embedding_model VARCHAR(128) NOT NULL COMMENT '创建时的 embedding 模型名（审计用）',
    vector_size     INT NOT NULL COMMENT '向量维度（与 embedding 模型一致，创建后不可改）',
    status          VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/disabled',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted         TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    UNIQUE KEY uk_rag_knowledge_bases_code (code),
    UNIQUE KEY uk_rag_knowledge_bases_collection (collection),
    INDEX idx_rag_knowledge_bases_status (status, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='向量知识库表（一个知识库对应一个 Qdrant 集合）';

-- ---------- 知识库文档表（对应迁移脚本 007_rag.sql） ----------
CREATE TABLE IF NOT EXISTS rag_documents (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    kb_id        BIGINT NOT NULL COMMENT '归属知识库ID（rag_knowledge_bases.id）',
    kb_code      VARCHAR(64) NOT NULL COMMENT '知识库编码快照（检索链路按它定位集合）',
    title        VARCHAR(255) NOT NULL COMMENT '文档标题（回喂大模型时作为出处）',
    source_type  VARCHAR(32) NOT NULL DEFAULT 'text' COMMENT '来源类型：text/file/url',
    source_key   VARCHAR(500) NOT NULL DEFAULT '' COMMENT '来源标识（文件对象键 / URL）',
    chunk_count  INT NOT NULL DEFAULT 0 COMMENT '切片数量',
    char_count   INT NOT NULL DEFAULT 0 COMMENT '正文字符数',
    status       VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/deleted',
    created_by   BIGINT NOT NULL DEFAULT 0 COMMENT '入库人用户ID（系统任务为 0）',
    created_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted      TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    INDEX idx_rag_documents_kb (kb_id, deleted, id),
    INDEX idx_rag_documents_kb_code (kb_code, deleted),
    CONSTRAINT fk_rag_documents_kb FOREIGN KEY (kb_id) REFERENCES rag_knowledge_bases (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文档表（正文与向量存 Qdrant，本表存元数据）';

-- ---------- MCP server 配置表（对应迁移脚本 013_mcp_servers.sql，api_key 列存 AES 密文） ----------
CREATE TABLE IF NOT EXISTS mcp_servers (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    name                VARCHAR(64) NOT NULL COMMENT 'server 名（工具名前缀，字母/数字/下划线/中划线）',
    enabled             TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用',
    transport_type      VARCHAR(16) NOT NULL DEFAULT 'http' COMMENT '传输类型：http/stdio',
    url                 VARCHAR(2048) NULL COMMENT 'Streamable HTTP 端点（transport_type=http 时必填）',
    command             VARCHAR(512) NULL COMMENT 'stdio 启动命令（transport_type=stdio 时必填）',
    args_json           TEXT NULL COMMENT 'stdio 启动参数（JSON 数组）',
    env_json            TEXT NULL COMMENT 'stdio 环境变量（JSON 对象）',
    api_key_cipher      VARCHAR(1024) NULL COMMENT 'API Key（AES 密文，明文禁止入库）',
    auth_header         VARCHAR(128) NULL COMMENT '自定义认证头名',
    auth_prefix         VARCHAR(64) NULL COMMENT '认证头值前缀（空串表示不加前缀）',
    allowed_agents_json TEXT NULL COMMENT '允许使用的 Agent 名（JSON 数组，空 = 全局可用）',
    request_timeout_ms  INT NOT NULL DEFAULT 30000 COMMENT '请求超时（毫秒）',
    connect_timeout_ms  INT NOT NULL DEFAULT 10000 COMMENT '连接超时（毫秒）',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted             TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    UNIQUE KEY uk_mcp_servers_name (name),
    INDEX idx_mcp_servers_enabled (enabled, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP server 配置表（用户新增的 MCP，替代 config/mcp-servers.json）';
