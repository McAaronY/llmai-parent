-- ============================================================
-- 唯一索引补丁（手工执行，且每个库只需执行一次）
--
-- 【为什么单独放，不放进 schema.sql】
-- schema.sql 在每次应用启动时都会自动执行，且表结构用 IF NOT EXISTS。
-- 但下面这几条 ALTER TABLE ADD UNIQUE KEY 对已存在的表不会因
-- IF NOT EXISTS 而幂等——重复执行会因「Duplicate key name」报错并中断启动。
-- 因此它们必须由运维在明确知道「目标库还是旧结构」时手工执行。
--
-- 【什么时候需要跑】
-- 只有当目标库的这几张表早于本轮唯一索引的引入时间时才需要。
-- 新库（先跑过 schema.sql 建表）已包含这些唯一索引，一律无需执行本文件。
--
-- 【执行前务必先做存在性检查 + 数据质量检查】
-- 直接执行 ADD UNIQUE KEY 会因目标列已有重复值而报错（Duplicate entry）。
-- 请先跑各段的 SELECT，确认目标列无重复、且索引不存在，再执行对应的 ALTER。
-- ============================================================


-- ------------------------------------------------------------
-- 补丁 1：users.username 唯一索引
-- 背景：登录/注册以 username 为业务键，靠 DB 唯一约束兜底并发重复注册
-- （应用层「先查再插」在并发下会漏，见 AGENTS.md §6.4/6.5）。
-- ------------------------------------------------------------
-- 先检查重复（返回 0 才允许建索引，否则需先人工合并重复账号）：
-- SELECT username, COUNT(*) AS c FROM users GROUP BY username HAVING c > 1;
-- 再检查索引是否已存在（返回 0 才需要执行下面的 ALTER）：
-- SELECT COUNT(*) FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'users'
--    AND INDEX_NAME = 'uk_users_username';

ALTER TABLE users ADD UNIQUE KEY uk_users_username (username);


-- ------------------------------------------------------------
-- 补丁 2：mes_production_plans.plan_code 唯一索引
-- 背景：生产计划以 plan_code 为业务编号，唯一索引兜底并发重复。
-- ------------------------------------------------------------
-- 先检查重复（返回 0 才允许建索引）：
-- SELECT plan_code, COUNT(*) AS c FROM mes_production_plans GROUP BY plan_code HAVING c > 1;
-- 再检查索引是否已存在：
-- SELECT COUNT(*) FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'mes_production_plans'
--    AND INDEX_NAME = 'uk_mes_plan_code';

ALTER TABLE mes_production_plans ADD UNIQUE KEY uk_mes_plan_code (plan_code);


-- ------------------------------------------------------------
-- 补丁 3：mes_work_orders.work_order_code 唯一索引
-- ------------------------------------------------------------
-- SELECT work_order_code, COUNT(*) AS c FROM mes_work_orders GROUP BY work_order_code HAVING c > 1;
-- SELECT COUNT(*) FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'mes_work_orders'
--    AND INDEX_NAME = 'uk_mes_work_order_code';

ALTER TABLE mes_work_orders ADD UNIQUE KEY uk_mes_work_order_code (work_order_code);


-- ------------------------------------------------------------
-- 补丁 4：mes_quality_inspections.inspection_batch_no 唯一索引
-- ------------------------------------------------------------
-- SELECT inspection_batch_no, COUNT(*) AS c FROM mes_quality_inspections GROUP BY inspection_batch_no HAVING c > 1;
-- SELECT COUNT(*) FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE()
--    AND TABLE_NAME = 'mes_quality_inspections'
--    AND INDEX_NAME = 'uk_mes_inspection_batch_no';

ALTER TABLE mes_quality_inspections ADD UNIQUE KEY uk_mes_inspection_batch_no (inspection_batch_no);