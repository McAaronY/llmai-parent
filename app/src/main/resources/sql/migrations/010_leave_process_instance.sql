-- 010: 请假申请关联 Flowable 流程实例
--
-- 背景：请假审批接入 Flowable 后，一条请假单对应一个流程实例。
-- 需要在请假单上保存实例 ID，用于「按单查流程进度」与「流程结束回写业务状态」。
--
-- 说明：
--   1. 允许为 NULL：历史存量请假单与未走流程的数据不会有实例 ID。
--   2. 加索引：流程结束监听器会按 process_instance_id 反查请假单。
--   3. 可重复执行：MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，这里用 information_schema 判断后动态执行，
--      与 FlowableSchemaInitializer 的做法保持一致。

SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'oa_leave_requests'
    AND COLUMN_NAME = 'process_instance_id'
);
SET @ddl := IF(@col_exists = 0,
  'ALTER TABLE oa_leave_requests ADD COLUMN process_instance_id VARCHAR(64) NULL COMMENT ''关联的 Flowable 流程实例ID'' AFTER status',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'oa_leave_requests'
    AND INDEX_NAME = 'idx_leave_requests_process_instance'
);
SET @ddl := IF(@idx_exists = 0,
  'ALTER TABLE oa_leave_requests ADD INDEX idx_leave_requests_process_instance (process_instance_id)',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
