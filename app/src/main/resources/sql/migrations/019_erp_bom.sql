-- ============================================================
-- 019：ERP 多层 BOM（物料清单）
--
-- 范围依据：docs/mes/erp-first-scope.md 第一档第 2 项
--
-- BOM 是什么：产品的「配方表」，只回答「这个产品由哪些东西、各多少构成」。
-- 它是静态技术资料，不产生工单、也不被工单产生；
-- 是工单要算用料时来查阅的字典（类比：菜谱不是订单）。
--
-- 为什么拆成主表 + 明细表：
--   一个产品对应多个组件，是一对多；
--   且一个产品可以有多个版本的 BOM（V1/V2），工单下达时要锁定版本。
--   塞进一张表会重复存产品信息，也无法做版本唯一约束。
--
-- 多层怎么表达：
--   erp_bom_item.parent_item_id 自引用 —— 组件挂在哪个上层组件下；
--   顶层组件该字段为 NULL。配合 line_level 冗余层级，避免每次递归都全表扫。
--
-- 层级为什么用冗余字段而不是每次递归算：
--   BOM 查询是高频操作（每次算用料、每次界面展示树），
--   每次现算递归代价高；line_level 写入时确定，查询时直接用。
-- ============================================================

-- 字符集声明：必须放在最前面（含中文，防 latin1 二次编码乱码）
SET NAMES utf8mb4;

-- ------------------------------------------------------------
-- BOM 主表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_bom (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id     BIGINT       NOT NULL COMMENT '租户ID',

    item_id       BIGINT       NOT NULL COMMENT '本 BOM 描述的产品ID（成品或半成品），指向 erp_item',
    bom_version   VARCHAR(32)  NOT NULL DEFAULT 'V1' COMMENT 'BOM 版本号，工单下达时锁定',
    base_qty      DECIMAL(18, 6) NOT NULL DEFAULT 1 COMMENT '基准产量，通常为 1，表示下方用量是「1 个产品」的用量',

    status        VARCHAR(32)  NOT NULL DEFAULT 'DRAFT'
        COMMENT '状态：DRAFT 草稿 / ACTIVE 生效 / OBSOLETE 作废。同一产品同一版本只能有一个 ACTIVE',

    effective_date DATE         DEFAULT NULL COMMENT '生效日期，为空表示立即生效',
    expire_date   DATE          DEFAULT NULL COMMENT '失效日期，为空表示长期有效',

    remark        VARCHAR(500)  DEFAULT NULL COMMENT '备注',
    created_by    BIGINT        DEFAULT NULL COMMENT '创建人',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by    BIGINT        DEFAULT NULL COMMENT '更新人',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted    TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no    INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    -- 同一租户下，一个产品的同一个版本只能有一份 BOM
    UNIQUE KEY uk_erp_bom_item_version (tenant_id, item_id, bom_version, is_deleted),
    KEY idx_erp_bom_status (tenant_id, status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP BOM 主表：哪个产品、哪个版本、什么状态';

-- ------------------------------------------------------------
-- BOM 明细表（支持多层）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS erp_bom_item (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    tenant_id       BIGINT       NOT NULL COMMENT '租户ID',
    bom_id          BIGINT       NOT NULL COMMENT '所属 BOM，指向 erp_bom',

    -- 层级结构：parent_item_id 为空表示挂在产品下的顶层组件
    parent_bom_item_id BIGINT    DEFAULT NULL COMMENT '上层组件行ID，NULL 表示顶层组件（自引用）',
    line_level      INT          NOT NULL DEFAULT 1 COMMENT '层级：1 顶层组件，2 次层……写入时确定，查询时直接用',

    component_item_id BIGINT     NOT NULL COMMENT '组件物料ID，指向 erp_item（可能是原材料，也可能是半成品）',
    qty_per         DECIMAL(18, 6) NOT NULL COMMENT '单件用量：生产 1 个上层组件需要多少本组件',
    unit            VARCHAR(16)  NOT NULL COMMENT '计量单位，冗余自物料主数据，便于单据直接显示',

    loss_rate       DECIMAL(9, 6) NOT NULL DEFAULT 0 COMMENT '损耗率，0~1 之间的小数，如 0.05 表示损耗 5%',
    semi_finished    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否半成品：1 需继续展开其 BOM 生产，0 是外购件直接领用',
    position_no     VARCHAR(64)   DEFAULT NULL COMMENT '位号，装配图中组件的位置编号，非必填',

    sort_order      INT          NOT NULL DEFAULT 0 COMMENT '同层排序',
    remark          VARCHAR(500)  DEFAULT NULL COMMENT '备注',
    created_by      BIGINT        DEFAULT NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT        DEFAULT NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 1 是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',

    PRIMARY KEY (id),
    KEY idx_erp_bom_item_bom (bom_id, is_deleted),
    -- 按组件反查「哪些产品用到了它」，BOM 反查是变更影响分析的常用操作
    KEY idx_erp_bom_item_component (tenant_id, component_item_id),
    KEY idx_erp_bom_item_parent (bom_id, parent_bom_item_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_general_ci COMMENT = 'ERP BOM 明细：产品由哪些组件构成，parent_bom_item_id 自引用支持多层';