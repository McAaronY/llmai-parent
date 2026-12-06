-- ============================================================
-- 011: 流程业务绑定 + 节点动态办理人（手工执行，旧库升级用）
--
-- 【背景】
-- 流程由前端可视化新建，代码无法预知：某条流程属于哪个业务、单据 ID 存在哪个变量、
-- 审批结果与审批人存在哪个变量。因此这些「约定」必须存库，代码按配置读取。
--
-- 【存放层级】
--   - 流程级 flowable_process_bindings：流程 key -> 业务类型 -> 单据 ID 定位方式
--   - 节点级 flowable_node_configs：某节点的办理人/结果/审批人取自哪个变量
--     （一条流程可有多个审批节点，各节点变量名可能不同，故放节点级）
--
-- 【说明】
--   MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，本文件为「手工执行一次」的迁移脚本，
--   重复执行会因列已存在而报 1060（可忽略）。
--   运行期自动补列由 FlowableSchemaInitializer 按 information_schema 判断后执行。
-- ============================================================

-- ---------- 节点配置扩展：动态办理人 / 审批变量名 ----------
ALTER TABLE flowable_node_configs
    ADD COLUMN assignee_variable VARCHAR(64) NULL COMMENT '办理人取自哪个流程变量（任务无办理人时赋值）',
    ADD COLUMN result_variable VARCHAR(64) NULL COMMENT '审批结果变量名，空默认 approved',
    ADD COLUMN approver_variable VARCHAR(64) NULL COMMENT '审批人变量名，空默认 approvedBy';

-- ---------- 流程业务绑定表（流程级配置） ----------
CREATE TABLE IF NOT EXISTS flowable_process_bindings (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key（BPMN process id）',
    business_type          VARCHAR(64) NOT NULL COMMENT '业务类型编码，对应业务处理器注册键，如 oa_leave',
    business_id_variable   VARCHAR(64) NULL COMMENT '业务单据ID所在的流程变量名；为空则用流程实例 businessKey',
    status                 INT NOT NULL DEFAULT 1 COMMENT '状态：1启用 0停用',
    remark                 VARCHAR(500) NULL COMMENT '备注',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_process_bindings (process_definition_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程业务绑定表';
