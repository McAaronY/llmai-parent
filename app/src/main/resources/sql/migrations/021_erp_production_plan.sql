-- ============================================================
-- 021：ERP 生产计划
--
-- 范围依据：docs/mes/erp-first-scope.md 第二档第 5 项「生产计划下发」
--
-- 这张表补的是「要生产什么、生产多少、什么时候生产」：
--   生产计划 → 下发 → MES 工单（source_type=MASTER_PLAN, source_no=计划单号）。
--
-- 为什么来源类型复用 MASTER_PLAN 而不新增 ERP_PLAN：
--   mes_production_order.source_type 的取值域里 MASTER_PLAN(主计划) 本来就是
--   为「由计划驱动的生产」设计的，语义完全吻合。新增 ERP_PLAN 属于重复枚举，
--   还会让「同一件事有两种来源写法」，下游统计口径反而乱。
--
-- 计划与工单的关系（一期）：
--   一张计划下发一张工单（一对一）。按数量/日期拆分成多张工单属于排产优化，
--   不在一期范围；表结构用 plan_no 唯一 + dispatched 标记即可支撑后续扩展。
--
-- 工序清单不在本表：
--   MES 工单创建强制要求工序清单，但工序属于「怎么生产」，应来自工艺路线。
--   工艺路线表尚未建设，一期由下发调用方随请求传入工序，本表不冗余存储。
-- ============================================================

-- 字符集声明：必须放在最前面（含中文，防 latin1 二次编码乱码）
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- 生产计划
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_production_plan (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id       BIGINT       NOT NULL COMMENT '租户ID',

    plan_no         VARCHAR(64)  NOT NULL COMMENT '计划单号，租户内唯一，下发时作为 MES 工单的 source_no',
    item_id         BIGINT       NOT NULL COMMENT '产出物料ID，引用 erp_item.id',
    plan_qty        DECIMAL(18,3) NOT NULL COMMENT '计划数量，必须大于 0',

    plan_start_date DATETIME              DEFAULT NULL COMMENT '计划开始时间',
    plan_end_date   DATETIME              DEFAULT NULL COMMENT '计划结束时间，不得早于开始时间',

    priority        INT          NOT NULL DEFAULT 0 COMMENT '优先级，数值越大越优先，传递给 MES 工单',
    remark          VARCHAR(500)          DEFAULT NULL COMMENT '备注',

    status          VARCHAR(32)  NOT NULL DEFAULT 'DRAFT'
        COMMENT '状态：DRAFT 草稿 / DISPATCHED 已下发 / CANCELLED 已作废。已下发的计划不可再改，作废后不可下发',

    dispatched      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已下发 MES 工单：0 否 / 1 是。防重复下发',
    mes_order_id    BIGINT                DEFAULT NULL COMMENT '下发后生成的 MES 工单ID，便于反向追溯',

    created_by      VARCHAR(64)           DEFAULT NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      VARCHAR(64)           DEFAULT NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 / 1 已删除',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',

    PRIMARY KEY (id),
    UNIQUE KEY uk_erp_production_plan_no (tenant_id, plan_no, is_deleted),
    KEY idx_erp_production_plan_item (item_id),
    KEY idx_erp_production_plan_status (status),
    KEY idx_erp_production_plan_start (plan_start_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='ERP 生产计划：驱动 MES 工单的上游单据';