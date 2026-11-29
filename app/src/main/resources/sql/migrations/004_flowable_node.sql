-- ============================================================
-- Flowable 工作流新增表补丁（手工执行，每库只需一次）
--
-- 【为什么单独放，不放进 schema.sql】
-- schema.sql 每次启动自动执行且用 IF NOT EXISTS，但本模块业务表
-- 由 llmai-flowable 的 FlowableSchemaInitializer 在
-- llmai.flowable.enabled=true 时自动创建。只有「开关关闭但需要
-- 预建表」或「旧库」场景才需要手工执行本文件。
-- 本文件全部用 IF NOT EXISTS，可安全重复执行，不会报错。
--
-- 【引擎表说明】
-- Flowable 引擎自身的 ACT_*/RUT_*/HIS_* 表由引擎 databaseSchemaUpdate
-- 自动创建，不在本文件范围内。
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
