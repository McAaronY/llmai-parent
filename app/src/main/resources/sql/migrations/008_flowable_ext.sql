-- ============================================================
-- Flowable 工作流能力补全补丁（手工执行，每库只需一次）
--
-- 【为什么单独放，不放进 schema.sql】
-- 本模块业务表由 llmai-flowable 的 FlowableSchemaInitializer 在
-- llmai.flowable.enabled=true 时自动创建（执行 classpath:sql/flowable-ext.sql）。
-- 本文件仅供「开关关闭但需要预建表」或「旧库」场景手工执行。
-- 全部 IF NOT EXISTS / IF NOT EXISTS 列判断，可安全重复执行。
-- ============================================================

-- ---------- 知会/抄送记录表 ----------
CREATE TABLE IF NOT EXISTS flowable_cc_records (
    id                     BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    process_instance_id    VARCHAR(64) NOT NULL COMMENT '流程实例ID',
    process_definition_key VARCHAR(255) NOT NULL COMMENT '流程定义Key',
    task_id                VARCHAR(64) NULL COMMENT '触发抄送的任务ID（发起时抄送为空）',
    activity_id            VARCHAR(255) NULL COMMENT '触发抄送的节点ID',
    sender_id              VARCHAR(64) NOT NULL COMMENT '抄送发起人用户ID',
    receiver_id            VARCHAR(64) NOT NULL COMMENT '抄送接收人用户ID',
    content                VARCHAR(2000) NULL COMMENT '抄送内容（说明/留言）',
    read_status            INT NOT NULL DEFAULT 0 COMMENT '阅读状态：1已读 0未读',
    read_at                DATETIME NULL COMMENT '阅读时间',
    created_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at             DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_flowable_cc_records (process_instance_id, task_id, receiver_id),
    INDEX idx_flowable_cc_records_receiver (receiver_id, read_status, id),
    INDEX idx_flowable_cc_records_instance (process_instance_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='流程知会/抄送记录表';

-- ---------- 节点配置扩展：多实例会签 ----------
-- MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，用存过判断列是否存在，保证幂等。
DROP PROCEDURE IF EXISTS add_flowable_node_config_multi_instance;
CREATE PROCEDURE add_flowable_node_config_multi_instance()
BEGIN
    IF NOT EXISTS(SELECT 1 FROM information_schema.columns
                  WHERE table_schema = DATABASE()
                    AND table_name = 'flowable_node_configs'
                    AND column_name = 'multi_instance_type') THEN
        ALTER TABLE flowable_node_configs
            ADD COLUMN multi_instance_type VARCHAR(20) NOT NULL DEFAULT 'none' COMMENT '会签类型：none 非会签/parallel 并行会签/sequential 串行会签',
            ADD COLUMN multi_instance_assignees VARCHAR(2000) NULL COMMENT '会签人用户ID（逗号分隔）',
            ADD COLUMN multi_instance_completion VARCHAR(20) NOT NULL DEFAULT 'all' COMMENT '会签完成条件：all 全部通过/any 任一通过/ratio 按比例',
            ADD COLUMN multi_instance_ratio INT NULL COMMENT '会签通过比例（%，1~100，仅 ratio 生效）',
            ADD COLUMN multi_instance_variable VARCHAR(64) NOT NULL DEFAULT 'assignee' COMMENT '会签人循环变量名（任务 assignee 表达式引用）';
    END IF;
END;
CALL add_flowable_node_config_multi_instance();
DROP PROCEDURE IF EXISTS add_flowable_node_config_multi_instance;
