-- ============================================================
-- 005: 文件上传记录表 file_records
-- 执行方式：手工在目标库执行一次（迁移脚本规范：只增不改，已执行后禁止修改）
-- 回滚方案：DROP TABLE IF EXISTS file_records;
-- ============================================================

CREATE TABLE IF NOT EXISTS file_records (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    object_key    VARCHAR(500) NOT NULL COMMENT '对象键（存储内相对路径，如 ai_image_files/img_xxx.png）',
    file_name     VARCHAR(255) NOT NULL COMMENT '原始文件名（用户视角，不含路径）',
    size          BIGINT NOT NULL DEFAULT 0 COMMENT '字节大小',
    content_type  VARCHAR(100) NULL COMMENT 'MIME 类型',
    bucket        VARCHAR(100) NOT NULL COMMENT '桶名（local 模式存 local）',
    source        VARCHAR(32) NOT NULL COMMENT '来源：ai_chat_upload/ai_image_generate/api_upload/legacy_local',
    uploader_id   BIGINT NOT NULL DEFAULT 0 COMMENT '上传人用户ID（未登录入口为 0）',
    uploader_name VARCHAR(100) NULL COMMENT '上传人用户名快照',
    status        VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT '状态：active/deleted',
    remark        VARCHAR(500) NULL COMMENT '备注（如会话 ID）',
    created_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_file_records_object_key (object_key),
    INDEX idx_file_records_source (source, created_at),
    INDEX idx_file_records_uploader (uploader_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件上传记录表（对象存储/本地文件审计）';
