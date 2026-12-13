-- ============================================================
-- 017：预置 MES 统一字典数据
--
-- 【问题现象】
-- 「统一字典」页面能维护数据，但业务表单（工单、制卡、报工、库存、不良）
-- 的下拉选项全部硬编码在前端代码里，字典形同虚设。
-- 用户因此提出「统一字典没有使用」。
--
-- 【原因分析】
-- 015 只建了 mes_dict 表结构与唯一索引，没有插入任何种子数据。
-- 前端拿不到可选值，只能把枚举写死在视图常量里
-- （create-order-dialog 的 SOURCE_TYPES/EXEC_MODES、master-data-view 的
--   ITEM_TYPES/TRACE_TYPES/CENTER_TYPES/LOCATION_TYPES、
--   nonconform-view 的 DISPOSITIONS、stock-view 的 STOCK_STATUSES 等）。
--
-- 【解决方案】
-- 预置「业务含义稳定、由 MES 定义而非用户自定义」的枚举字典，
-- 让前端可以从字典拉取选项。
--
-- 字典类型的划分原则（重要，后续新增请遵守）：
--   1. 进字典：值域由 MES 系统定义、不随租户变化的技术枚举
--      （缺陷代码、处置结论、库存状态、追溯粒度、物料/工作中心/库位类型等）。
--      这些改了会影响代码里的状态机判断，属于「系统配置」。
--   2. 不进字典：纯展示用的状态文案（工单状态、流转卡状态、工序状态）。
--      它们是状态机的枚举，改字典不能让状态机多认一个状态，
--      放进字典只会造成「字典里有但代码不认」的假象。
--
-- 【可重复执行】
-- 用 NOT EXISTS 判重，重复执行不会产生重复行。
-- 唯一索引为 (factory_id, dict_type, dict_code)。
--
-- 【回滚方案】
--   DELETE FROM mes_dict WHERE factory_id = 1 AND dict_type IN (
--     'DEFECT_CODE','DISPOSITION','STOCK_STATUS','TRACE_GRANULARITY',
--     'ITEM_TYPE','CENTER_TYPE','LOCATION_TYPE','EXEC_MODE','EXEC_SOURCE');
-- ============================================================

-- ------------------------------------------------------------
-- 字符集声明：必须放在最前面。
-- 本脚本含中文，若客户端默认字符集不是 utf8mb4，中文会按 latin1 二次编码存成乱码
-- （现象：库里存 `è¿”å·¥` 而不是 `返工`）。这里显式声明，任何客户端导入都安全。
-- ------------------------------------------------------------
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- 不良代码 DEFECT_CODE
-- 不良登记必填，值域由质量部门定义；现场按需在此增删。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'DEFECT_CODE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'D01' AS code, '外观缺陷' AS label, 1 AS sort_order
    UNION ALL SELECT 'D02', '尺寸超差', 2
    UNION ALL SELECT 'D03', '性能不达标', 3
    UNION ALL SELECT 'D04', '装配错误', 4
    UNION ALL SELECT 'D05', '来料不良', 5
    UNION ALL SELECT 'D09', '其他', 9
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'DEFECT_CODE' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 处置结论 DISPOSITION
-- 不良处置必填，直接决定后续物料流向。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'DISPOSITION', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'REWORK' AS code, '返工' AS label, 1 AS sort_order
    UNION ALL SELECT 'CONCESSION', '让步接收', 2
    UNION ALL SELECT 'SCRAP', '报废', 3
    UNION ALL SELECT 'RETURN', '退供应商', 4
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'DISPOSITION' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 库存状态 STOCK_STATUS
-- 影响可用量计算：只有 NORMAL 可投料。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'STOCK_STATUS', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'NORMAL' AS code, '正常' AS label, 1 AS sort_order
    UNION ALL SELECT 'PENDING_QC', '待检', 2
    UNION ALL SELECT 'FROZEN', '冻结', 3
    UNION ALL SELECT 'SCRAPPED', '报废', 4
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'STOCK_STATUS' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 追溯粒度 TRACE_GRANULARITY
-- 物料建定时选定，决定这个物料按批次还是按序列号追溯。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'TRACE_GRANULARITY', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'NONE' AS code, '不追溯' AS label, 1 AS sort_order
    UNION ALL SELECT 'BATCH', '按批次追溯', 2
    UNION ALL SELECT 'SN', '按序列号追溯', 3
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'TRACE_GRANULARITY' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 物料类型 ITEM_TYPE
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'ITEM_TYPE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'RAW' AS code, '原料' AS label, 1 AS sort_order
    UNION ALL SELECT 'SEMI', '半成品', 2
    UNION ALL SELECT 'FINISHED', '成品', 3
    UNION ALL SELECT 'AUXILIARY', '辅料', 4
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'ITEM_TYPE' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 工作中心类型 CENTER_TYPE
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'CENTER_TYPE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'WORKSTATION' AS code, '工位' AS label, 1 AS sort_order
    UNION ALL SELECT 'LINE', '产线', 2
    UNION ALL SELECT 'ROBOT_STATION', '机器人工位', 3
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'CENTER_TYPE' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 库位类型 LOCATION_TYPE
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'LOCATION_TYPE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'LINE_SIDE' AS code, '线边库' AS label, 1 AS sort_order
    UNION ALL SELECT 'WAREHOUSE', '仓库', 2
    UNION ALL SELECT 'QC_HOLD', '待检区', 3
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'LOCATION_TYPE' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 执行方式 EXEC_MODE
-- 工序级：人工执行还是机器人执行。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'EXEC_MODE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'MANUAL' AS code, '人工' AS label, 1 AS sort_order
    UNION ALL SELECT 'AUTO', '机器人', 2
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'EXEC_MODE' AND d.dict_code = t.code
);

-- ------------------------------------------------------------
-- 报工来源 EXEC_SOURCE
-- 区分人工报工与设备自动报工。
-- ------------------------------------------------------------
INSERT INTO mes_dict (tenant_id, factory_id, dict_type, dict_code, dict_label, sort_order, status, version_no, created_at, updated_at, is_deleted)
SELECT 1, 1, 'EXEC_SOURCE', t.code, t.label, t.sort_order, 'active', 0, NOW(), NOW(), 0
FROM (
    SELECT 'MANUAL' AS code, '人工报工' AS label, 1 AS sort_order
    UNION ALL SELECT 'ROBOT', '机器人报工', 2
    UNION ALL SELECT 'PLC', 'PLC 自动报工', 3
) t
WHERE NOT EXISTS (
    SELECT 1 FROM mes_dict d
    WHERE d.factory_id = 1 AND d.dict_type = 'EXEC_SOURCE' AND d.dict_code = t.code
);