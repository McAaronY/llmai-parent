-- ============================================================
-- 020：ERP 供应商与采购入库
--
-- 范围依据：docs/mes/erp-first-scope.md 第一档第 3 项 + 第二档第 4 项
--
-- 这两张表补的是「原材料从哪来」：
--   供应商 → 采购入库单 → 确认后调 MES /stock/inbound 生成库存。
--
-- 为什么供应商表这么薄：
--   一期只做「能下单、能收货」，
--   账期、资质、评级、价格历史都属于采购管理深化，不在 MES 上游的必需范围内。
--   字段宁可少，也不要留一堆永远为空的列。
--
-- 入库单与 MES 库存的边界（重要）：
--   erp_purchase_receipt 是【ERP 的凭证】——记录「向谁买了什么、多少、多少钱」；
--   mes_stock 是【MES 的台账】——记录「仓库里现在有多少」。
--   两者不合并：凭证要留痕可追溯，台账要实时准确。
--   入库单确认后调 MES 入库接口写台账，凭证本身不直接改库存。
-- ============================================================

-- 字符集声明：必须放在最前面（含中文，防 latin1 二次编码乱码）
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- 供应商
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_supplier (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id       BIGINT       NOT NULL COMMENT '租户ID',

    supplier_code   VARCHAR(64)  NOT NULL COMMENT '供应商编码，租户内唯一',
    supplier_name   VARCHAR(200) NOT NULL COMMENT '供应商名称',

    contact_person  VARCHAR(64)           DEFAULT NULL COMMENT '联系人',
    contact_phone   VARCHAR(32)           DEFAULT NULL COMMENT '联系电话',
    address         VARCHAR(300)          DEFAULT NULL COMMENT '地址',
    tax_no          VARCHAR(64)           DEFAULT NULL COMMENT '纳税人识别号',

    status          VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE'
        COMMENT '状态：ACTIVE 合作中 / INACTIVE 已暂停 / BLOCKED 已拉黑。拉黑的供应商不能再下单',

    remark          VARCHAR(500)          DEFAULT NULL COMMENT '备注',
    created_by      BIGINT                DEFAULT NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT                DEFAULT NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    UNIQUE KEY uk_erp_supplier_code (tenant_id, supplier_code, is_deleted),
    KEY idx_erp_supplier_name (tenant_id, supplier_name)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP 供应商档案';

-- ------------------------------------------------------------
-- 采购入库单（主表）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_purchase_receipt (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id       BIGINT       NOT NULL COMMENT '租户ID',

    receipt_no      VARCHAR(64)  NOT NULL COMMENT '入库单号，系统自动生成',
    supplier_id     BIGINT       NOT NULL COMMENT '供应商ID，指向 erp_supplier',

    receipt_date    DATE         NOT NULL COMMENT '入库日期',
    warehouse_id    BIGINT                DEFAULT NULL COMMENT '入库到哪个库位，指向 mes_location；为空表示入库时由操作人指定',

    status          VARCHAR(32)  NOT NULL DEFAULT 'DRAFT'
        COMMENT '状态：DRAFT 草稿 / CONFIRMED 已入库（已写入 MES 库存）/ CANCELLED 已作废',

    -- 金额与数量汇总，由明细汇总而来，便于列表直接显示而不必逐单聚合明细
    total_qty       DECIMAL(18, 6) NOT NULL DEFAULT 0 COMMENT '入库总数量（按物料单位分别累计无意义，此处仅作明细行数与总量的粗略参考）',
    item_kinds      INT          NOT NULL DEFAULT 0 COMMENT '物料种类数',
    total_amount    DECIMAL(18, 4)        DEFAULT NULL COMMENT '入库总金额',

    mes_inbound_done TINYINT     NOT NULL DEFAULT 0
        COMMENT '是否已同步 MES 库存：0 未同步 1 已同步。用于确认失败后重试，避免重复入库',

    remark          VARCHAR(500)          DEFAULT NULL COMMENT '备注',
    created_by      BIGINT                DEFAULT NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT                DEFAULT NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    UNIQUE KEY uk_erp_receipt_no (tenant_id, receipt_no, is_deleted),
    KEY idx_erp_receipt_supplier (tenant_id, supplier_id),
    KEY idx_erp_receipt_status (tenant_id, status),
    KEY idx_erp_receipt_date (tenant_id, receipt_date)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP 采购入库单：向供应商买了什么';

-- ------------------------------------------------------------
-- 采购入库单明细
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_purchase_receipt_item (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id       BIGINT       NOT NULL COMMENT '租户ID',
    receipt_id      BIGINT       NOT NULL COMMENT '所属入库单',

    item_id         BIGINT       NOT NULL COMMENT '物料ID，指向 erp_item',
    qty             DECIMAL(18, 6) NOT NULL COMMENT '入库数量（基本单位）',
    unit            VARCHAR(16)  NOT NULL COMMENT '计量单位，冗余自物料主数据',

    unit_price      DECIMAL(18, 4)        DEFAULT NULL COMMENT '单价',
    amount          DECIMAL(18, 4)        DEFAULT NULL COMMENT '金额 = 数量 × 单价',

    batch_no        VARCHAR(64)           DEFAULT NULL COMMENT '批次号，追溯用；物料 trace_type=BATCH 时应填',
    produce_date    DATE                  DEFAULT NULL COMMENT '生产日期',
    expire_date     DATE                  DEFAULT NULL COMMENT '过期日期，可按保质期天数推算',

    remark          VARCHAR(500)          DEFAULT NULL COMMENT '备注',
    created_by      BIGINT                DEFAULT NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT                DEFAULT NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    KEY idx_erp_receipt_item_receipt (receipt_id, is_deleted),
    KEY idx_erp_receipt_item_item (tenant_id, item_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP 采购入库单明细';