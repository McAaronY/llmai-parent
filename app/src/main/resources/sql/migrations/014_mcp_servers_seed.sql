-- ============================================================
-- 014: 内置 MCP server 种子数据（原 application-dev.yml 中的 5 个默认服务）
-- 执行方式：在 013 之后手工执行一次；已存在同名记录则跳过（幂等）。
-- 说明：api_key_cipher 留空，认证头走 application.yml 的 llm.mcp.* 全局配置
--       （FUYAO_API_KEY 环境变量），避免把密钥写进 SQL 文件。
-- 回滚方案：DELETE FROM mcp_servers WHERE name IN (...); （谨慎：会删掉用户同名配置）
-- ============================================================

INSERT INTO mcp_servers
    (name, enabled, transport_type, url, command, args_json, env_json,
     api_key_cipher, auth_header, auth_prefix, allowed_agents_json,
     request_timeout_ms, connect_timeout_ms, deleted)
SELECT * FROM (
    SELECT 'fuyao-a-share' AS name, 1 AS enabled, 'http' AS transport_type,
           'https://fuyao.aicubes.cn/mcp/a-share' AS url,
           CAST(NULL AS CHAR) AS command, CAST(NULL AS CHAR) AS args_json, CAST(NULL AS CHAR) AS env_json,
           CAST(NULL AS CHAR) AS api_key_cipher, CAST(NULL AS CHAR) AS auth_header, CAST(NULL AS CHAR) AS auth_prefix,
           '[]' AS allowed_agents_json, 30000 AS request_timeout_ms, 10000 AS connect_timeout_ms, 0 AS deleted
    UNION ALL SELECT 'fuyao-a-share-index', 1, 'http', 'https://fuyao.aicubes.cn/mcp/a-share-index',
           NULL, NULL, NULL, NULL, NULL, NULL, '[]', 30000, 10000, 0
    UNION ALL SELECT 'fuyao-fund', 1, 'http', 'https://fuyao.aicubes.cn/mcp/fund',
           NULL, NULL, NULL, NULL, NULL, NULL, '[]', 30000, 10000, 0
    UNION ALL SELECT 'fuyao-meta', 1, 'http', 'https://fuyao.aicubes.cn/mcp/meta',
           NULL, NULL, NULL, NULL, NULL, NULL, '[]', 30000, 10000, 0
    UNION ALL SELECT 'shotcut', 1, 'stdio', NULL,
           '/usr/local/bin/uvx',
           '["--with", "cryptography<50", "shotcut-mcp"]',
           '{"MELT_BIN":"/Applications/Shotcut.app/Contents/MacOS/melt","FFPROBE_BIN":"/Applications/Shotcut.app/Contents/MacOS/ffprobe"}',
           NULL, NULL, NULL, '["videoAgent"]', 120000, 10000, 0
) AS seed
WHERE NOT EXISTS (SELECT 1 FROM mcp_servers existing WHERE existing.name = seed.name);
