-- ============================================================
-- 006: 用户管理 —— 账号状态列 + 员工资料表 user_profiles
-- 执行方式：手工在目标库执行一次（迁移脚本规范：只增不改，已执行后禁止修改）
-- 回滚方案：
--   DROP TABLE IF EXISTS user_profiles;
--   ALTER TABLE users DROP COLUMN status;
-- ============================================================

-- ---------- 1. users 增加账号状态列 ----------
-- 放在 users 而非 user_profiles：登录校验与鉴权回查是热路径，避免多一次 join。
-- 历史数据自动填充 'enabled'（DEFAULT 生效于存量行）。
-- 说明：ADD COLUMN 不是幂等操作，重复执行会报 Duplicate column name，执行前请先确认列不存在：
--   SELECT COUNT(*) FROM information_schema.COLUMNS
--    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'status';

ALTER TABLE users
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'enabled'
        COMMENT '账号状态：enabled启用/disabled禁用/deleted已删除' AFTER role;

-- 唯一索引 uk_users_username 已存在；逻辑删除时用户名改为「原名#deleted#ID」释放原用户名，
-- 因此无需调整唯一索引。

-- ---------- 2. 员工资料表 user_profiles ----------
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
