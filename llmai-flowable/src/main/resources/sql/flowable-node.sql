-- ============================================================
-- Flowable 工作流业务表（模块内可执行脚本，单一事实来源）
--
-- 由 FlowableSchemaInitializer 在 llmai.flowable.enabled=true 时
-- 通过 ScriptUtils 执行。全部 IF NOT EXISTS，幂等可重复执行。
--
-- 与 app/src/main/resources/sql/migrations/004_flowable_node.sql、
-- app/src/main/resources/sql/schema.sql 中同名表保持一致（三处内容相同，
-- 本文件是运行期实际执行的版本）。
-- 引擎自身的 ACT_*/RUT_*/HIS_* 表由 Flowable 引擎 databaseSchemaUpdate 建，不在此。
-- ============================================================

-- ---------- 流程节点配置表 ----------
CREATE TABLE IF NOT EXISTS flowable_node_configs (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    activity_id            VARCHAR(255) NOT NULL COMMENT 'BPMN节点ID',
    activity_name          VARCHAR(255) NULL COMMENT '节点名称快照',
    roles                  VARCHAR(500) NULL COMMENT '绑定角色编码（逗号分隔）',
    users                  VARCHAR(500) NULL COMMENT '绑定用户ID（逗号分隔）',
    event_start            INT NOT NULL DEFAULT 0 COMMENT '记录节点开始事件：1是 0否',
    event_result           INT NOT NULL DEFAULT 0 COMMENT '记录节点结果事件：1是 0否',
    reject_target          VARCHAR(255) NULL COMMENT '审批退回目标节点ID',
    multi_instance_type    VARCHAR(20) NOT NULL DEFAULT 'none' COMMENT '会签类型：none 非会签/parallel 并行会签/sequential 串行会签',
    multi_instance_assignees VARCHAR(2000) NULL COMMENT '会签人用户ID（逗号分隔）',
    multi_instance_completion VARCHAR(20) NOT NULL DEFAULT 'all' COMMENT '会签完成条件：all 全部通过/ratio 按比例',
    multi_instance_ratio   INT NULL COMMENT '会签通过比例（%，1~100，仅 ratio 生效）',
    multi_instance_variable VARCHAR(64) NOT NULL DEFAULT 'assignee' COMMENT '会签人循环变量名（任务 assignee 表达式引用）',
    assignee_variable      VARCHAR(64) NULL COMMENT '办理人取自哪个流程变量（任务无办理人时赋值）',
    result_variable        VARCHAR(64) NULL COMMENT '审批结果变量名，空默认 approved',
    approver_variable      VARCHAR(64) NULL COMMENT '审批人变量名，空默认 approvedBy',
    candidate_departments  VARCHAR(500) NULL COMMENT '审批人部门ID（逗号分隔，部门内所有人可审）',
    candidate_roles        VARCHAR(500) NULL COMMENT '审批人角色编码（逗号分隔，角色内所有人可审）',
    candidate_users        VARCHAR(500) NULL COMMENT '审批人用户ID（逗号分隔，仅指定人可审）',
    countersign_departments VARCHAR(500) NULL COMMENT '会签人部门ID（逗号分隔）',
    countersign_roles      VARCHAR(500) NULL COMMENT '会签人角色编码（逗号分隔）',
    countersign_users      VARCHAR(500) NULL COMMENT '会签人用户ID（逗号分隔）',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_node_configs (process_definition_key, activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程节点配置表';

-- ---------- 流程节点事件记录表 ----------
CREATE TABLE IF NOT EXISTS flowable_node_events (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_instance_id    VARCHAR(64) NOT NULL COMMENT '流程实例ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    activity_id            VARCHAR(255) NOT NULL COMMENT 'BPMN节点ID',
    activity_name          VARCHAR(255) NULL COMMENT '节点名称快照',
    event_type             VARCHAR(20) NOT NULL COMMENT '事件类型：start/complete/cancel',
    node_context           MEDIUMTEXT NULL COMMENT '节点内容（事件时刻流程变量JSON快照）',
    occurred_at            DATETIME NOT NULL COMMENT '事件发生时间',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_flowable_node_events_instance (process_instance_id, id),
    INDEX idx_flowable_node_events_def_key (process_definition_key, activity_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程节点事件记录表';

-- ---------- 流程业务绑定表（流程级配置） ----------
-- 流程由前端可视化新建，代码无法预知流程属于哪个业务、单据ID在哪个变量，
-- 因此把「流程 key -> 业务类型 -> 单据定位方式」存库，运行时按配置分发到业务处理器。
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
