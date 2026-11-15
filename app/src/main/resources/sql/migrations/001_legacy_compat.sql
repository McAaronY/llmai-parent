-- ============================================================
-- 老库兼容补丁（手工执行，且每个库只需执行一次）
--
-- 【为什么单独放，不放进 schema.sql】
-- schema.sql 在每次应用启动时都会自动执行。其中 15 条 CREATE TABLE 都是
-- IF NOT EXISTS 形式，重复执行不会报错（幂等）。
-- 但下面 3 条是 ALTER TABLE，MySQL 不支持 ADD COLUMN IF NOT EXISTS：
--   第一次执行 → 成功
--   第二次执行 → 报 "Duplicate column name"，应用启动失败
-- 所以它们不能进启动脚本，必须由运维在明确知道「这个库还是旧结构」时手工跑。
--
-- 【什么时候需要跑】
-- 只有当目标库的表结构早于下面这些列/索引的引入时间时。三个补丁对应
-- 原 SchemaInitializer 里的三个 ensureXxx() 方法，各自带存在性检查。
-- 新库（先跑过 schema.sql 建表）一律不需要执行本文件。
--
-- 【执行前务必先做存在性检查】
-- 直接执行 ALTER 会因重复而报错并中断。请先跑下面注释里的 SELECT，
-- 结果为 0 时才执行对应的 ALTER。
-- ============================================================


-- ------------------------------------------------------------
-- 补丁 1：users 表补 role 列
-- 背景：早期用户表没有角色概念，全部是普通用户。
-- 默认值 'user' 保证存量账号不会被误升为管理员。
-- ------------------------------------------------------------
-- 先检查（返回 0 才需要执行下面的 ALTER）：
-- SELECT COUNT(*) FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'users'
--    AND COLUMN_NAME = 'role';

ALTER TABLE users ADD COLUMN role VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '角色：user/admin';


-- ------------------------------------------------------------
-- 补丁 2：users 表补 password_version 列
-- 背景：让「修改密码后旧 JWT 立即失效」这个能力可以平滑上线。
-- 存量用户的历史密码都没有变更过，显式置 0，与将来新签发 token 里的 claim 对齐；
-- 否则该列为 NULL 时，校验逻辑会把所有老账号判成已失效。
-- ------------------------------------------------------------
-- 先检查：
-- SELECT COUNT(*) FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'users'
--    AND COLUMN_NAME = 'password_version';

ALTER TABLE users ADD COLUMN password_version INT NOT NULL DEFAULT 0 COMMENT '密码版本号，改密后自增，用于使旧JWT失效';

-- 补列后必须回填，仅影响历史行；新行由 DEFAULT 0 保证
UPDATE users SET password_version = 0 WHERE password_version IS NULL;


-- ------------------------------------------------------------
-- 补丁 3：bots.token 唯一索引
-- 背景：迁移规格 15.2 要求 upsert 幂等，靠 token 唯一性保证。
-- 注意 token(255)：token 列是 TEXT 类型，TEXT 不能整体做唯一索引，
-- 必须截取前缀。这会带来一个已知限制——前 255 字符相同但更长的 token
-- 会被判为重复。Telegram Bot Token 的实际格式（<数字>:<35位串>）
-- 远短于 255，故无影响；若将来接入其他平台的长 token，需重新评估此设计。
-- ------------------------------------------------------------
-- 先检查：
-- SELECT COUNT(*) FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'bots'
--    AND INDEX_NAME = 'uk_bots_token';

-- 执行前先确认无重复 token，否则 ALTER 会失败：
-- SELECT token, COUNT(*) AS c FROM bots GROUP BY token HAVING c > 1;

ALTER TABLE bots ADD UNIQUE KEY uk_bots_token (token(255));
