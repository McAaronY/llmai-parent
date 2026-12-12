-- ============================================================
-- 015: MES 一期重构（依据《MES 系统模块与数据表设计说明（含机器人工位）》）
-- 范围：一期 15 张表，跑通「工单下达 → 派工 → 扫码进站 → 报工 → 扣库存 → 出站 → 追溯」闭环
-- 执行方式：在 014 之后手工执行一次；全部为 CREATE TABLE IF NOT EXISTS，可重复执行
-- 说明：
--   1. 所有业务表带 tenant_id / factory_id（设计原则 5：租户与工厂隔离）；
--      一期单工厂，默认值 1，由 MesFactoryContext 统一注入。
--   2. 公共字段（id/tenant_id/factory_id/status/remark/created_by/created_at/
--      updated_by/updated_at/is_deleted/version_no）按设计 §4.1 统一约定，
--      本文件不再逐表重复注释。
--   3. 工单、报工、库存流水、检验、追溯关系禁止物理删除（设计 §4.4）。
--   4. 旧表 mes_production_plans / mes_work_orders / mes_quality_inspections /
--      mes_work_order_reports / mes_work_order_exceptions 保留不动，
--      数据迁移见文件末尾注释，旧接口已标 @Deprecated。
-- 回滚方案：DROP TABLE 本文件新建的 15 张表（见文件末尾注释），旧表未受影响
-- ============================================================

-- ------------------------------------------------------------
-- 域 1：主数据
-- ------------------------------------------------------------

-- 工厂：顶层数据权限单位
CREATE TABLE IF NOT EXISTS mes_factory (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_code    VARCHAR(64)  NOT NULL COMMENT '工厂编码',
    factory_name    VARCHAR(200) NOT NULL COMMENT '工厂名称',
    address         VARCHAR(500) NULL COMMENT '工厂地址',
    timezone        VARCHAR(64)  NOT NULL DEFAULT 'Asia/Shanghai' COMMENT '时区',
    status          VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '状态：active(启用)/disabled(停用)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_factory_code (tenant_id, factory_code),
    KEY idx_mes_factory_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES工厂表';

-- 工作中心/工位：派工与能力核算的最小单位，含人工/自动化标识
CREATE TABLE IF NOT EXISTS mes_work_center (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    workshop_id     BIGINT       NULL COMMENT '所属车间ID',
    center_code     VARCHAR(64)  NOT NULL COMMENT '工作中心编码',
    center_name     VARCHAR(200) NOT NULL COMMENT '工作中心名称',
    center_type     VARCHAR(32)  NOT NULL DEFAULT 'MANUAL' COMMENT '类型：MANUAL(人工工位)/AUTO(自动工位)/HYBRID(人机协同)',
    capacity_per_hour DECIMAL(12, 3) NULL COMMENT '每小时产能（件）',
    status          VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '状态：active(启用)/disabled(停用)/maintenance(维护中)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_work_center_code (factory_id, center_code),
    KEY idx_mes_work_center_type (center_type),
    KEY idx_mes_work_center_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES工作中心（工位）表';

-- 物料主数据：追溯粒度字段是整个追溯体系的总开关
CREATE TABLE IF NOT EXISTS mes_item (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    item_code       VARCHAR(64)  NOT NULL COMMENT '物料编码，与 ERP 编码对齐',
    item_name       VARCHAR(200) NOT NULL COMMENT '物料名称',
    item_type       VARCHAR(32)  NOT NULL COMMENT '类型：RAW(原材料)/SEMI(半成品)/FINISHED(成品)/AUXILIARY(辅料)',
    spec            VARCHAR(200) NULL COMMENT '规格型号',
    unit            VARCHAR(16)  NOT NULL COMMENT '基本计量单位',
    trace_type      VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT '追溯粒度：NONE(不追溯)/BATCH(批次)/SN(序列号)',
    shelf_life_days INT          NOT NULL DEFAULT 0 COMMENT '保质期天数，0表示不管控',
    default_version VARCHAR(32)  NULL COMMENT '默认版本号',
    standard_cost   DECIMAL(18, 4) NOT NULL DEFAULT 0 COMMENT '标准成本，供线边金额参考，不做财务过账',
    status          VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '状态：active(启用)/disabled(停用)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_item_code (factory_id, item_code),
    KEY idx_mes_item_type (item_type),
    KEY idx_mes_item_trace_type (trace_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES物料主数据表';

-- ------------------------------------------------------------
-- 域 2：计划与工单
-- ------------------------------------------------------------

-- 生产工单：带四个版本快照，下达后不再变更
CREATE TABLE IF NOT EXISTS mes_production_order (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    order_no        VARCHAR(64)  NOT NULL COMMENT '工单号，唯一索引，扫码查单高频',
    source_type     VARCHAR(32)  NOT NULL DEFAULT 'MANUAL' COMMENT '来源类型：SALES_ORDER(销售订单)/MASTER_PLAN(主计划)/MANUAL(手工)',
    source_no       VARCHAR(64)  NULL COMMENT '来源单号',
    item_id         BIGINT       NOT NULL COMMENT '产出物料ID',
    plan_qty        DECIMAL(18, 3) NOT NULL COMMENT '计划数量',
    item_version    VARCHAR(32)  NULL COMMENT '下达时锁定的物料版本',
    bom_version     VARCHAR(32)  NULL COMMENT '下达时锁定的BOM版本',
    routing_version VARCHAR(32)  NULL COMMENT '下达时锁定的工艺版本',
    robot_program_version VARCHAR(32) NULL COMMENT '下达时锁定的机器人程序版本',
    plan_start_time DATETIME     NULL COMMENT '计划开工时间，APS回写',
    plan_end_time   DATETIME     NULL COMMENT '计划完工时间，APS回写',
    actual_start_time DATETIME   NULL COMMENT '首道工序报工时回写',
    actual_end_time DATETIME     NULL COMMENT '末道工序完工时回写',
    priority        INT          NOT NULL DEFAULT 0 COMMENT '优先级，派工排序依据',
    status          VARCHAR(32)  NOT NULL DEFAULT 'DRAFT' COMMENT '状态机：DRAFT(草稿)/RELEASED(已下达)/IN_PROGRESS(生产中)/PAUSED(暂停)/COMPLETED(完工)/CLOSED(关闭)/CANCELLED(取消)',
    process_instance_id VARCHAR(64) NULL COMMENT '关联的BPMN流程实例ID，可空',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是（工单禁止物理删除）',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_production_order_no (factory_id, order_no),
    KEY idx_mes_production_order_status (status),
    KEY idx_mes_production_order_item (item_id),
    KEY idx_mes_production_order_plan_time (plan_start_time, plan_end_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES生产工单表';

-- 工单工序计划：工单拆到工序，是派工、报工、进度统计的共同挂载点
CREATE TABLE IF NOT EXISTS mes_operation_plan (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    order_id        BIGINT       NOT NULL COMMENT '所属工单ID',
    op_seq          INT          NOT NULL COMMENT '工序序号，组合唯一',
    op_name         VARCHAR(200) NOT NULL COMMENT '工序名称',
    routing_operation_id BIGINT  NULL COMMENT '来源工序定义，保留标准工时与检验方案',
    work_center_id  BIGINT       NULL COMMENT '实际执行工作中心，可不同于默认值',
    work_group_id   BIGINT       NULL COMMENT '派工班组ID',
    exec_mode       VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT '本次执行方式：MANUAL(人工派工)/AUTO(机器人任务下发)',
    plan_qty        DECIMAL(18, 3) NULL COMMENT '工序计划数量',
    plan_start_time DATETIME     NULL COMMENT '工序计划开始时间',
    plan_end_time   DATETIME     NULL COMMENT '工序计划结束时间',
    qty_ok          DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '报工合格数汇总回写',
    qty_ng          DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '报工不良数汇总回写',
    qty_rework      DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '报工返工数汇总回写',
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING_DISPATCH' COMMENT '状态机：PENDING_DISPATCH(待派工)/DISPATCHED(已派工)/IN_PROGRESS(生产中)/COMPLETED(已完成)/PAUSED(暂停)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_operation_plan_seq (order_id, op_seq),
    KEY idx_mes_operation_plan_work_center (work_center_id),
    KEY idx_mes_operation_plan_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES工单工序计划表';

-- 领料任务与齐套结果
CREATE TABLE IF NOT EXISTS mes_pick_task (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    order_id        BIGINT       NOT NULL COMMENT '所属工单ID',
    operation_plan_id BIGINT     NULL COMMENT '所属工序计划ID，可空表示整单领料',
    item_id         BIGINT       NOT NULL COMMENT '物料ID',
    required_qty    DECIMAL(18, 3) NOT NULL COMMENT '需求数量（按BOM用量×1+损耗率折算）',
    picked_qty      DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '已领数量',
    location_id     BIGINT       NULL COMMENT '目标库位ID',
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT '状态机：PENDING(待领料)/PARTIAL(部分领料)/COMPLETED(已齐套)/CANCELLED(取消)',
    checked_at      DATETIME     NULL COMMENT '齐套校验时间',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    KEY idx_mes_pick_task_order (order_id),
    KEY idx_mes_pick_task_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES领料任务表';

-- ------------------------------------------------------------
-- 域 3：车间执行
-- ------------------------------------------------------------

-- 流转卡：一张卡对应一个批次或一个序列号，工序之间的流转靠它
CREATE TABLE IF NOT EXISTS mes_work_card (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    card_no         VARCHAR(64)  NOT NULL COMMENT '流转卡号，唯一，二维码打印内容',
    order_id        BIGINT       NOT NULL COMMENT '所属工单ID',
    item_id         BIGINT       NOT NULL COMMENT '物料ID',
    qty             DECIMAL(18, 3) NOT NULL COMMENT '卡内数量',
    batch_no        VARCHAR(64)  NULL COMMENT '批次号，按物料trace_type择一填写',
    sn              VARCHAR(64)  NULL COMMENT '序列号，按物料trace_type择一填写',
    current_op_seq  INT          NULL COMMENT '当前所在工序序号，进站出站时更新',
    work_center_id  BIGINT       NULL COMMENT '当前所在工位ID，进站出站时更新',
    status          VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT '状态机：PENDING(待加工)/IN_PROGRESS(在制)/PENDING_QC(待检)/COMPLETED(已完工)/SCRAPPED(报废)/FROZEN(冻结)',
    last_scan_at    DATETIME     NULL COMMENT '最后一次扫码时间',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是（流转卡禁止物理删除）',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_work_card_no (factory_id, card_no),
    KEY idx_mes_work_card_order (order_id),
    KEY idx_mes_work_card_batch (batch_no),
    KEY idx_mes_work_card_sn (sn),
    KEY idx_mes_work_card_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES流转卡表';

-- 工序报工记录：人与机器人共用的报工表，靠 exec_source 区分
CREATE TABLE IF NOT EXISTS mes_operation_report (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    report_no       VARCHAR(64)  NOT NULL COMMENT '报工单号，唯一',
    order_id        BIGINT       NOT NULL COMMENT '工单ID，追溯的关键锚点',
    operation_plan_id BIGINT     NOT NULL COMMENT '工序计划ID',
    work_card_id    BIGINT       NULL COMMENT '流转卡ID',
    work_center_id  BIGINT       NULL COMMENT '工位ID',
    operator_id     BIGINT       NULL COMMENT '操作工ID，自动执行可空',
    robot_station_id BIGINT      NULL COMMENT '机器人工作站ID，自动执行必填',
    exec_source     VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT '执行来源：MANUAL(人工扫码)/ROBOT(机器人推送)/PLC(设备直连)',
    qty_ok          DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '合格数量',
    qty_ng          DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '不良数量',
    qty_scrap       DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '报废数量',
    qty_rework      DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '返工数量，四者之和等于投入',
    labor_minutes   DECIMAL(12, 2) NULL COMMENT '人工工时（分钟）',
    machine_minutes DECIMAL(12, 2) NULL COMMENT '设备工时（分钟）',
    start_time      DATETIME     NOT NULL COMMENT '加工开始时间',
    end_time        DATETIME     NULL COMMENT '加工结束时间',
    robot_task_id   VARCHAR(64)  NULL COMMENT '机器人任务号，幂等去重用，人工报工为空',
    robot_program_version VARCHAR(32) NULL COMMENT '实际运行的机器人程序版本，质量追溯必须能回答',
    param_snapshot  JSON         NULL COMMENT '关键工艺参数快照，焊接电流、扭矩、压力等',
    status          VARCHAR(32)  NOT NULL DEFAULT 'CONFIRMED' COMMENT '状态：CONFIRMED(已确认)/REVERSED(已冲销)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是（报工禁止物理删除，只能冲销）',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_operation_report_no (factory_id, report_no),
    UNIQUE KEY uk_mes_operation_report_robot_task (robot_task_id),
    KEY idx_mes_operation_report_order (order_id),
    KEY idx_mes_operation_report_operation_plan (operation_plan_id),
    KEY idx_mes_operation_report_work_card (work_card_id),
    KEY idx_mes_operation_report_start_time (start_time),
    KEY idx_mes_operation_report_exec_source (exec_source)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES工序报工记录表';

-- 报工产生的不良明细
CREATE TABLE IF NOT EXISTS mes_nonconform (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    report_id       BIGINT       NOT NULL COMMENT '来源报工记录ID',
    order_id        BIGINT       NOT NULL COMMENT '工单ID',
    work_card_id    BIGINT       NULL COMMENT '流转卡ID',
    item_id         BIGINT       NOT NULL COMMENT '物料ID',
    batch_no        VARCHAR(64)  NULL COMMENT '批次号',
    sn              VARCHAR(64)  NULL COMMENT '序列号',
    defect_code     VARCHAR(32)  NOT NULL COMMENT '不良代码（取 mes_dict）',
    defect_desc     VARCHAR(500) NULL COMMENT '不良描述',
    qty             DECIMAL(18, 3) NOT NULL COMMENT '不良数量',
    disposition     VARCHAR(32)  NULL COMMENT '处置方式：REWORK(返工)/CONCESSION(让步接收)/SCRAP(报废)/RETURN(退料)，审批完成后回写',
    process_instance_id VARCHAR(64) NULL COMMENT '关联的BPMN流程实例ID',
    status          VARCHAR(32)  NOT NULL DEFAULT 'OPEN' COMMENT '状态机：OPEN(待处理)/DISPOSING(处置中)/CLOSED(已关闭)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    KEY idx_mes_nonconform_report (report_id),
    KEY idx_mes_nonconform_order (order_id),
    KEY idx_mes_nonconform_defect_code (defect_code),
    KEY idx_mes_nonconform_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES不良明细表';

-- ------------------------------------------------------------
-- 域 4：线边物料
-- ------------------------------------------------------------

-- 线边库位：MES 只关心「工位旁边有什么」
CREATE TABLE IF NOT EXISTS mes_location (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    location_code   VARCHAR(64)  NOT NULL COMMENT '库位编码',
    location_name   VARCHAR(200) NOT NULL COMMENT '库位名称',
    work_center_id  BIGINT       NULL COMMENT '绑定的工作中心ID，线边库位必填',
    location_type   VARCHAR(32)  NOT NULL DEFAULT 'LINE_SIDE' COMMENT '类型：LINE_SIDE(线边库)/WAREHOUSE(暂存区)/QC_HOLD(待检区)',
    max_capacity    DECIMAL(18, 3) NULL COMMENT '最大容量',
    status          VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '状态：active(启用)/disabled(停用)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_location_code (factory_id, location_code),
    KEY idx_mes_location_work_center (work_center_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES线边库位表';

-- 库存余额：物料+批次+序列号+库位四者组合唯一
CREATE TABLE IF NOT EXISTS mes_stock (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    item_id         BIGINT       NOT NULL COMMENT '物料ID',
    batch_no        VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '批次号，不启用批次时为空串（参与唯一索引，不可为NULL）',
    sn              VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '序列号，不启用序列号时为空串（参与唯一索引，不可为NULL）',
    location_id     BIGINT       NOT NULL COMMENT '库位ID',
    qty_on_hand     DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '现有量',
    qty_allocated   DECIMAL(18, 3) NOT NULL DEFAULT 0 COMMENT '已分配量，可用量 = 现有 - 已分配',
    stock_status    VARCHAR(32)  NOT NULL DEFAULT 'NORMAL' COMMENT '库存状态：NORMAL(正常，唯一可投料)/PENDING_QC(待检)/FROZEN(冻结)/SCRAPPED(报废)',
    expire_at       DATETIME     NULL COMMENT '过期时间，按保质期天数推算',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_stock_combo (factory_id, item_id, batch_no, sn, location_id),
    KEY idx_mes_stock_item (item_id),
    KEY idx_mes_stock_location (location_id),
    KEY idx_mes_stock_status (stock_status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES线边库存余额表';

-- 库存流水：所有增减的唯一依据，余额任何变动必须同事务写一条流水
CREATE TABLE IF NOT EXISTS mes_stock_transaction (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    trans_no        VARCHAR(64)  NOT NULL COMMENT '流水号，唯一',
    trans_type      VARCHAR(32)  NOT NULL COMMENT '类型：IN(入库)/PICK(领料)/BACKFLUSH(倒冲)/RETURN(退料)/TRANSFER(调拨)/COUNT_ADJUST(盘点调整)/SCRAP(报废)',
    item_id         BIGINT       NOT NULL COMMENT '物料ID',
    batch_no        VARCHAR(64)  NULL COMMENT '批次或序列号（trace_type=SN 时放序列号）',
    sn              VARCHAR(64)  NULL COMMENT '序列号，批次追溯时为空',
    qty             DECIMAL(18, 3) NOT NULL COMMENT '发生数量，出库记负数或按方向字段区分',
    from_location_id BIGINT      NULL COMMENT '出库库位',
    to_location_id  BIGINT       NULL COMMENT '入库库位',
    ref_order_id    BIGINT       NULL COMMENT '业务来源工单ID，追溯时据此反查哪道工序消耗了这批料',
    ref_operation_plan_id BIGINT NULL COMMENT '业务来源工序计划ID',
    ref_report_id   BIGINT       NULL COMMENT '业务来源报工记录ID',
    trans_time      DATETIME     NOT NULL COMMENT '发生时间，日报与OEE汇总依赖它',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是（流水禁止物理删除）',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_stock_transaction_no (factory_id, trans_no),
    KEY idx_mes_stock_transaction_item (item_id, batch_no),
    KEY idx_mes_stock_transaction_time (trans_time),
    KEY idx_mes_stock_transaction_order (ref_order_id),
    KEY idx_mes_stock_transaction_type (trans_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES库存流水表';

-- ------------------------------------------------------------
-- 域 7：追溯
-- ------------------------------------------------------------

-- 追溯关系：投入产出关系，一行代表一次「某些原料变成某些产出」
CREATE TABLE IF NOT EXISTS mes_trace_relation (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    src_type        VARCHAR(16)  NOT NULL COMMENT '投入对象类型：BATCH(批次)/SN(序列号)',
    src_id          VARCHAR(64)  NOT NULL COMMENT '投入对象值（批次号或序列号）',
    dst_type        VARCHAR(16)  NOT NULL COMMENT '产出对象类型：BATCH/SN',
    dst_id          VARCHAR(64)  NOT NULL COMMENT '产出对象值',
    order_id        BIGINT       NOT NULL COMMENT '发生在哪张工单',
    operation_plan_id BIGINT     NULL COMMENT '哪道工序',
    work_card_id    BIGINT       NULL COMMENT '哪张流转卡',
    exec_source     VARCHAR(16)  NULL COMMENT '人工还是机器人执行，追溯时能定位到具体工位与程序版本',
    robot_station_id BIGINT      NULL COMMENT '机器人工作站ID',
    robot_program_version VARCHAR(32) NULL COMMENT '机器人程序版本',
    qty             DECIMAL(18, 3) NOT NULL COMMENT '发生数量与时间，正向反向查询都按时间建索引',
    occurred_at     DATETIME     NOT NULL COMMENT '发生时间',
    remark          VARCHAR(500) NULL COMMENT '备注（与 MesBaseEntity 一致：凡继承基类的表都有此列）',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是（追溯关系禁止物理删除）',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    KEY idx_mes_trace_relation_src (src_type, src_id, occurred_at),
    KEY idx_mes_trace_relation_dst (dst_type, dst_id, occurred_at),
    KEY idx_mes_trace_relation_order (order_id),
    KEY idx_mes_trace_relation_work_card (work_card_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES追溯关系表';

-- ------------------------------------------------------------
-- 支撑层
-- ------------------------------------------------------------

-- 统一字典：不良代码、停机原因、工序类型、报工类型、处置方式，禁止在业务表里写死字符串
CREATE TABLE IF NOT EXISTS mes_dict (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID，0表示全局共享',
    dict_type       VARCHAR(32)  NOT NULL COMMENT '字典类型：DEFECT_CODE(不良代码)/DOWN_REASON(停机原因)/OP_TYPE(工序类型)/REPORT_TYPE(报工类型)/DISPOSITION(处置方式)',
    dict_code       VARCHAR(32)  NOT NULL COMMENT '字典编码',
    dict_label      VARCHAR(200) NOT NULL COMMENT '字典显示名',
    sort_order      INT          NOT NULL DEFAULT 0 COMMENT '排序号，越小越靠前',
    parent_code     VARCHAR(32)  NULL COMMENT '父级编码，用于级联字典',
    ext_attr        JSON         NULL COMMENT '扩展属性',
    status          VARCHAR(32)  NOT NULL DEFAULT 'active' COMMENT '状态：active(启用)/disabled(停用)',
    remark          VARCHAR(500) NULL COMMENT '备注',
    created_by      BIGINT       NULL COMMENT '创建人',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_by      BIGINT       NULL COMMENT '更新人',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    is_deleted      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
    version_no      INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    UNIQUE KEY uk_mes_dict_type_code (factory_id, dict_type, dict_code),
    KEY idx_mes_dict_type (dict_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES统一字典表';

-- 操作审计日志：独立表，不承载业务语义
CREATE TABLE IF NOT EXISTS mes_audit_log (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    tenant_id       BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
    factory_id      BIGINT       NOT NULL DEFAULT 1 COMMENT '工厂ID',
    biz_type        VARCHAR(32)  NOT NULL COMMENT '业务类型：PRODUCTION_ORDER/OPERATION_PLAN/WORK_CARD/OPERATION_REPORT/STOCK等',
    biz_id          BIGINT       NOT NULL COMMENT '业务记录ID',
    action          VARCHAR(32)  NOT NULL COMMENT '动作：CREATE/UPDATE/RELEASE/PAUSE/RESUME/COMPLETE/REPORT等',
    from_status     VARCHAR(32)  NULL COMMENT '迁移前状态',
    to_status       VARCHAR(32)  NULL COMMENT '迁移后状态',
    operator_id     BIGINT       NULL COMMENT '操作人ID',
    operator_name   VARCHAR(64)  NULL COMMENT '操作人名称',
    detail          TEXT         NULL COMMENT '变更明细：存人类可读的中文描述，不用 JSON（审计明细不做结构化查询，用 JSON 反而要求写入方拼合法 JSON）',
    occurred_at     DATETIME     NOT NULL COMMENT '发生时间',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    KEY idx_mes_audit_log_biz (biz_type, biz_id),
    KEY idx_mes_audit_log_time (occurred_at),
    KEY idx_mes_audit_log_operator (operator_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'MES操作审计日志表';

-- ------------------------------------------------------------
-- 一期种子数据：默认工厂（单工厂场景，factory_id=1）
-- ------------------------------------------------------------
INSERT INTO mes_factory (tenant_id, factory_code, factory_name, status)
SELECT 1, 'F001', '默认工厂', 'active'
WHERE NOT EXISTS (SELECT 1 FROM mes_factory existing WHERE existing.factory_code = 'F001');

-- ------------------------------------------------------------
-- 旧数据迁移方案（按需手工执行，非本文件默认动作）
-- 说明：旧表 mes_work_orders 与新表 mes_production_order 字段语义差异较大，
--       迁移前需人工核对；此处仅给出映射关系，不自动执行，避免误搬脏数据。
--   mes_work_orders.work_order_code      → mes_production_order.order_no
--   mes_work_orders.product_id           → mes_item.item_code（需先在 mes_item 建对应物料）
--   mes_work_orders.planned_quantity     → mes_production_order.plan_qty
--   mes_work_orders.status（小写）        → mes_production_order.status（大写枚举）
--       pending→DRAFT / released→RELEASED / in_progress→IN_PROGRESS
--       paused→PAUSED / completed→COMPLETED / cancelled→CANCELLED
--   mes_work_orders.actual_quantity      → 由各工序报工汇总，不直接搬
-- 回滚方案：
--   DROP TABLE IF EXISTS mes_trace_relation, mes_audit_log, mes_dict,
--     mes_stock_transaction, mes_stock, mes_location, mes_nonconform,
--     mes_operation_report, mes_work_card, mes_pick_task, mes_operation_plan,
--     mes_production_order, mes_item, mes_work_center, mes_factory;
-- ------------------------------------------------------------