-- ============================================================
-- 016：修正 MES 一期建表的两处列定义问题
--
-- 【问题现象 1】查追溯接口 500
--   GET /api/mes/trace/order/{id}、/api/mes/trace/work-card/{id} 返回 500：
--   Unknown column 'remark' in 'field list'
--
-- 【原因分析 1】
--   MesTraceRelationEntity 继承 MesBaseEntity，基类含 remark 字段，
--   MyBatis-Plus 会把实体全部字段拼进 SELECT 列表；
--   而 015 建 mes_trace_relation 时漏了 remark 列（其余 14 张表都有）。
--   写入不受影响（INSERT 只写非空字段），所以缺陷只在「查追溯」时暴露。
--
-- 【问题现象 2】审计日志一条都写不进去
--   每次业务操作都打 ERROR：
--   Invalid JSON text: "Invalid value." ... for column 'mes_audit_log.detail'
--
-- 【原因分析 2】
--   mes_audit_log.detail 建为 JSON 类型，但服务层写入的是人类可读中文
--   （如「合格=8.0 不良=2.0」），不是合法 JSON，被 MySQL 直接拒绝。
--   审计明细并不需要结构化查询，改成 TEXT 即可；
--   若保留 JSON，则要求每个调用方自己拼 JSON，反而容易再犯同样的错。
--
-- 【解决方案】
--   1) 给 mes_trace_relation 补 remark 列；
--   2) 把 mes_audit_log.detail 由 JSON 改为 TEXT。
--   同时已把 015 的建表语句一并修正，新建库不再需要执行本文件。
--
-- 【可重复执行】
--   MySQL 的 ADD COLUMN / MODIFY COLUMN 不支持 IF NOT EXISTS，
--   因此用 information_schema 判断后再执行；重复执行无副作用。
--
-- 【回滚方案】
--   ALTER TABLE mes_trace_relation DROP COLUMN remark;
--   ALTER TABLE mes_audit_log MODIFY COLUMN detail JSON NULL
--     COMMENT '变更明细（字段级差异）';
--   （回滚 detail 类型前需先确认没有中文明细写入，否则会再次报 Invalid JSON text）
-- ============================================================

-- ---------- 1. mes_trace_relation 补 remark 列 ----------
SET @col_remark = (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'mes_trace_relation'
      AND COLUMN_NAME = 'remark'
);

SET @ddl_remark = IF(
    @col_remark = 0,
    'ALTER TABLE mes_trace_relation ADD COLUMN remark VARCHAR(500) NULL COMMENT ''备注（与 MesBaseEntity 一致：凡继承基类的表都有此列）'' AFTER occurred_at',
    'SELECT ''mes_trace_relation.remark 已存在，跳过'' AS msg'
);

PREPARE stmt_remark FROM @ddl_remark;
EXECUTE stmt_remark;
DEALLOCATE PREPARE stmt_remark;

-- ---------- 2. mes_audit_log.detail 由 JSON 改为 TEXT ----------
SET @col_type = (
    SELECT DATA_TYPE
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'mes_audit_log'
      AND COLUMN_NAME = 'detail'
);

SET @ddl_detail = IF(
    @col_type = 'json',
    'ALTER TABLE mes_audit_log MODIFY COLUMN detail TEXT NULL COMMENT ''变更明细：存人类可读的中文描述，不用 JSON''',
    'SELECT CONCAT(''mes_audit_log.detail 当前类型='', IFNULL(@col_type, ''列不存在''), ''，跳过'') AS msg'
);

PREPARE stmt_detail FROM @ddl_detail;
EXECUTE stmt_detail;
DEALLOCATE PREPARE stmt_detail;