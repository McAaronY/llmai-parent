-- ============================================================
-- RBAC（基于角色的访问控制）新增表补丁（手工执行，每库只需一次）
--
-- 【为什么单独放，不放进 schema.sql】
-- schema.sql 每次启动自动执行且用 IF NOT EXISTS，但本文件包含
-- CREATE TABLE IF NOT EXISTS 之外还需要注意：schema.sql 会建库时
-- 顺带建好这四张表；只有「旧库（早于 RBAC 引入时间）」才需要手工执行本文件。
-- 本文件全部用 IF NOT EXISTS，可安全重复执行，不会报错。
--
-- 【seed 数据幂等】
-- INSERT IGNORE + 唯一键（rbac_role_group.code / rbac_role.code）保证重复执行不报错。
-- ============================================================

-- ---------- 第 16/19 张表：角色分组 ----------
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

-- ---------- 第 17/19 张表：角色 ----------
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

-- ---------- 第 18/19 张表：用户-角色关联 ----------
CREATE TABLE IF NOT EXISTS rbac_user_role (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    user_id    BIGINT NOT NULL COMMENT '用户ID（users.id）',
    role_id    BIGINT NOT NULL COMMENT '角色ID（rbac_role.id）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_rbac_user_role (user_id, role_id),
    INDEX idx_rbac_user_role_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色关联表';

-- ---------- 第 19/19 张表：API 权限点 ----------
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

-- ---------- 内置角色种子数据（幂等） ----------
INSERT IGNORE INTO rbac_role_group (code, name, sort_order) VALUES ('platform', '平台管理组', 1);
INSERT IGNORE INTO rbac_role (code, name, builtin) VALUES ('admin', '管理员', 1);
INSERT IGNORE INTO rbac_role (code, name, builtin) VALUES ('user', '普通用户', 1);