-- ============================================================
-- 018：ERP 物料主数据
--
-- 范围依据：docs/mes/erp-first-scope.md 第一档第 1 项
--
-- 为什么物料归 ERP：
--   物料是集团级主数据，采购、生产、库存、成本都要引用同一份，
--   两处各存一份必然不一致。此前 MES 自建 mes_item 属于「ERP 未开工时的权宜」，
--   现在 ERP 开工，物料主数据统一由本表承载。
--
-- 与 mes_item 的关系（重要）：
--   mes_item 保留但改为【只读缓存】，由本表同步而来。
--   原因：MES 需要脱离 ERP 独立运行（如车间断网），且 MES 大量存量代码
--   与外键引用 mes_item，直接废弃会牵连过广。
--   同步方向单一：erp_item → mes_item，禁止反向写回。
--
-- 注意：本表【没有 factory_id】。
--   物料是集团级主数据，不属于某个工厂；
--   「某工厂用哪些物料」是另一回事，由后续的工厂物料清单表达。
--   这也是它与 mes_item 结构上的关键差异。
-- ============================================================

-- 字符集声明：必须放在最前面。
-- 本脚本含中文，若客户端默认字符集不是 utf8mb4，中文会按 latin1 二次编码存成乱码
-- （现象：库里存 `è¿”å·¥` 而不是 `返工`）。这里显式声明，任何客户端导入都安全。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS erp_item (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id         BIGINT       NOT NULL COMMENT '租户ID，SaaS 或多事业部隔离',

    item_code         VARCHAR(64)  NOT NULL COMMENT '物料编码，租户内唯一',
    item_name         VARCHAR(200) NOT NULL COMMENT '物料名称',

    item_type         VARCHAR(32)  NOT NULL COMMENT '物料类型：RAW 原料 / SEMI 半成品 / FINISHED 成品 / AUXILIARY 辅料',
    spec              VARCHAR(200)          DEFAULT NULL COMMENT '规格型号',
    unit              VARCHAR(16)  NOT NULL COMMENT '基本计量单位，如 PCS/KG/M',

    -- 追溯与保质期
    trace_type        VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT '追溯粒度：NONE 不追溯 / BATCH 按批次 / SN 按序列号',
    shelf_life_days   INT                   DEFAULT NULL COMMENT '保质期天数，NULL 表示不过期',

    -- 版本：BOM 与工艺都要锁定版本，此处给默认版本
    default_version   VARCHAR(32)           DEFAULT 'V1' COMMENT '默认版本号，工单下达时未指定则取此值',

    -- 采购属性：只有原料/辅料需要，成品/半成品此三项为空
    purchase_unit     VARCHAR(16)           DEFAULT NULL COMMENT '采购单位，与基本单位可能不同（如按箱采购按个领用）',
    convert_ratio     DECIMAL(18, 6)        DEFAULT NULL COMMENT '采购单位到基本单位的换算率，如 1箱=12PCS 则填 12',
    is_purchased      TINYINT      NOT NULL DEFAULT 1 COMMENT '是否外购：1 是（走采购）0 否（自产，需 BOM）',
    default_supplier_id BIGINT              DEFAULT NULL COMMENT '默认供应商，指向 erp_supplier',

    standard_cost     DECIMAL(18, 4)        DEFAULT NULL COMMENT '标准成本，用于成本核算，非必填',

    -- 状态用大写三态，与 mes_item 的小写两态（active/disabled）不同，这是刻意的：
    --   ERP 需要 OBSOLETE（淘汰）——物料停用后若仍在 BOM 中被引用，应能区分
    --   「暂时不用」与「永久废弃」，MES 侧没有这个语义。
    --   同步到 mes_item 时做映射：ACTIVE→active，INACTIVE/OBSOLETE→disabled。
    status            VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE 启用 / INACTIVE 停用 / OBSOLETE 淘汰',
    remark            VARCHAR(500)          DEFAULT NULL COMMENT '备注',

    created_by        BIGINT                DEFAULT NULL COMMENT '创建人',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by        BIGINT                DEFAULT NULL COMMENT '更新人',
    updated_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no        INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    -- 物料编码在租户内唯一（逻辑删除的记录不占用编码，故带上 is_deleted）
    UNIQUE KEY uk_erp_item_tenant_code (tenant_id, item_code, is_deleted),
    KEY idx_erp_item_type (tenant_id, item_type),
    KEY idx_erp_item_name (tenant_id, item_name)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP 物料主数据：集团级主数据，采购/生产/库存/成本共用';