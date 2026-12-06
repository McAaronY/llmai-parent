-- 流程节点办理人范围（部门/角色/用户 多选）
--
-- 为什么需要：流程由前端可视化新建，审批节点要能选「某个部门 / 某个角色 / 某个人」作为
-- 可办理范围，运行时按当前办理人反查其部门与角色判断是否有权限；前端不再手填用户ID。
--
-- 审批人与会签人各一套范围：candidate_* 为审批人（任意一人可办），
-- countersign_* 为会签人（全部或按比例都要办）。
--
-- 幂等说明：MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，本脚本仅用于老库一次性升级；
-- 运行期新库由 llmai-flowable 模块的 sql/flowable-node.sql 建表，并由
-- FlowableSchemaInitializer 按 information_schema 自动补列，可重复执行。

ALTER TABLE flowable_node_configs
    ADD COLUMN candidate_departments   VARCHAR(500) NULL COMMENT '审批人部门ID（逗号分隔，部门内所有人可审）',
    ADD COLUMN candidate_roles         VARCHAR(500) NULL COMMENT '审批人角色编码（逗号分隔，角色内所有人可审）',
    ADD COLUMN candidate_users         VARCHAR(500) NULL COMMENT '审批人用户ID（逗号分隔，仅指定人可审）',
    ADD COLUMN countersign_departments VARCHAR(500) NULL COMMENT '会签人部门ID（逗号分隔）',
    ADD COLUMN countersign_roles       VARCHAR(500) NULL COMMENT '会签人角色编码（逗号分隔）',
    ADD COLUMN countersign_users       VARCHAR(500) NULL COMMENT '会签人用户ID（逗号分隔）';
