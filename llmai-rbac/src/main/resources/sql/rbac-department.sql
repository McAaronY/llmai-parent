-- ============================================================
-- 部门模块建表脚本（模块内可执行脚本，单一事实来源）
--
-- 由 llmai-rbac 的 DepartmentSchemaInitializer 在应用启动时通过
-- ScriptUtils 执行。全部 IF NOT EXISTS，幂等可重复执行。
--
-- 与 app/src/main/resources/sql/migrations/009_department.sql、
-- app/src/main/resources/sql/schema.sql 中同名表保持一致。
-- ============================================================

-- ---------- 部门表 ----------
CREATE TABLE IF NOT EXISTS departments (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    code        VARCHAR(50)  NOT NULL COMMENT '部门编码，全局唯一',
    name        VARCHAR(100) NOT NULL COMMENT '部门名称',
    parent_id   BIGINT       NULL COMMENT '上级部门ID，NULL表示顶级部门',
    leader_id   BIGINT       NULL COMMENT '部门负责人用户ID（审批流程的“部门主管”取此值）',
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

-- ---------- 部门成员表 ----------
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
