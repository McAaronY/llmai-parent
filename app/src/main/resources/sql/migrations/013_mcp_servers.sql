-- ============================================================
-- 013: MCP server 配置（用户新增的 MCP 统一存数据库，不再写 config/mcp-servers.json）
-- 执行方式：手工在目标库执行一次（迁移脚本规范：只增不改，已执行后禁止修改）
-- 回滚方案：DROP TABLE IF EXISTS mcp_servers;
-- 注意：api_key 列存 AES 密文（AesCipher），禁止明文入库。
-- ============================================================

CREATE TABLE IF NOT EXISTS mcp_servers (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键ID',
    name                VARCHAR(64) NOT NULL COMMENT 'server 名（工具名前缀，字母/数字/下划线/中划线）',
    enabled             TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用',
    transport_type      VARCHAR(16) NOT NULL DEFAULT 'http' COMMENT '传输类型：http/stdio',
    url                 VARCHAR(2048) NULL COMMENT 'Streamable HTTP 端点（transport_type=http 时必填）',
    command             VARCHAR(512) NULL COMMENT 'stdio 启动命令（transport_type=stdio 时必填）',
    args_json           TEXT NULL COMMENT 'stdio 启动参数（JSON 数组）',
    env_json            TEXT NULL COMMENT 'stdio 环境变量（JSON 对象）',
    api_key_cipher      VARCHAR(1024) NULL COMMENT 'API Key（AES 密文，明文禁止入库）',
    auth_header         VARCHAR(128) NULL COMMENT '自定义认证头名',
    auth_prefix         VARCHAR(64) NULL COMMENT '认证头值前缀（空串表示不加前缀）',
    allowed_agents_json TEXT NULL COMMENT '允许使用的 Agent 名（JSON 数组，空 = 全局可用）',
    request_timeout_ms  INT NOT NULL DEFAULT 30000 COMMENT '请求超时（毫秒）',
    connect_timeout_ms  INT NOT NULL DEFAULT 10000 COMMENT '连接超时（毫秒）',
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted             TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
    UNIQUE KEY uk_mcp_servers_name (name),
    INDEX idx_mcp_servers_enabled (enabled, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP server 配置表（用户新增的 MCP，替代 config/mcp-servers.json）';
