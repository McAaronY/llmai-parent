# MCP 接入指南（部署 / 配置 / 调优）

> 本文档是 **从零部署 + 调优 + 排错** 的实操手册。架构理解请看 [MCP_ARCHITECTURE.md](./MCP_ARCHITECTURE.md)。

## 一、3 分钟快速接入

### 1.1 前置条件

| 条件 | 说明 |
|---|---|
| JDK 21+ | 本项目基于 Spring Boot 4.1 + JDK 21 |
| Maven 3.9+ | 编译/打包 |
| MCP server 接入凭证 | 例如 fuyao 的 `X-api-key`，本文以 fuyao 为例 |

### 1.2 环境变量

```bash
# 必需：MCP server 鉴权（4 个 fuyao server 共用）
export FUYAO_API_KEY=<你的 fuyao key>

# 可选：覆盖 LLM 默认 key
export LLM_API_KEY=<你的 LLM key>
```

> 项目**已支持**的 MCP server：fuyao-a-share / fuyao-a-share-index / fuyao-fund / fuyao-meta
> （在 `app/src/main/resources/application-dev.yml` 里已配好 4 个 server URL，无需手动加）

### 1.3 启动

```bash
# 编译 + 启动
mvn -pl app -am compile spring-boot:run

# 或者打包后运行
mvn -pl app package
java -jar app/target/llmai-app-1.0-SNAPSHOT.jar
```

### 1.4 验证启动成功

启动日志应看到：
```
🔌 开始连接 MCP servers: [fuyao-a-share, fuyao-a-share-index, fuyao-fund, fuyao-meta]
✅ MCP [fuyao-a-share] 连接成功（N 个工具已注册，耗时 XXXms）
✅ MCP [fuyao-a-share-index] 连接成功（...）
...
📊 financeAgent 聚合 [fuyao-a-share] 工具 N 个
📊 financeAgent 聚合 [fuyao-a-share-index] 工具 N 个
📊 financeAgent 聚合 [fuyao-fund] 工具 N 个
📊 financeAgent 聚合 [fuyao-meta] 工具 N 个
📝 financeAgent.route-example 来自 yml 配置
✅ financeAgent 已注册，绑定 X 个 MCP 工具
```

## 二、配置参考

### 2.1 完整 yml 片段

```yaml
llm:
  # 全局 LLM（既有配置）
  base-url: https://api.openai.com/v1
  api-key: ${LLM_API_KEY}
  default-model: gpt-4o-mini

  # ===== MCP 鉴权（4 个 server 共用）=====
  mcp:
    api-key: ${FUYAO_API_KEY}
    auth-header: X-api-key          # 自定义头名；高德类用 Authorization
    auth-prefix: ""                 # 不加 Bearer；高德类用 "Bearer"

  # ===== MCP servers 列表：已在数据库管理，不再写 yml =====
  # 从 2026-12-11 起，MCP server 配置统一存表 mcp_servers，
  # 由管理页 /api/admin/mcp/servers 新增/修改/删除，应用启动时从库加载并连接。
  # 内置的 fuyao-a-share / fuyao-a-share-index / fuyao-fund / fuyao-meta / shotcut
  # 由迁移脚本 014_mcp_servers_seed.sql 作为种子数据写入。
  # 上面的 llm.mcp.* 仍作为全局默认认证信息（单 server 未配时使用）。

  # ===== Agent 配置 =====
  agents:
    financeAgent:
      desc: 金融数据分析师，专门查询 A 股 / 基金 / 指数 / 市场概况
      route-example: |
        查贵州茅台股价=>fuyao-a-share__get_stock_quote
        上证指数今天点位=>fuyao-a-share-index__get_index_quote
        易方达蓝筹精选净值=>fuyao-fund__get_fund_info
        今天市场怎么样=>fuyao-meta__get_market_overview
      rag-metadata:
        knowledge-bases:
          - finance-glossary
          - annual-reports
          - macro-concepts
        description: 金融术语词典 / 上市公司年报 / 宏观经济概念
      base-url: ${LLM_BASE_URL}
      model: qwen3.7-plus
      temperature: 0.1
```

### 2.2 鉴权方式示例

| MCP 服务 | auth-header | auth-prefix | 最终 HTTP 头 |
|---|---|---|---|
| **fuyao** | `X-api-key` | `""` | `X-api-key: <your-key>` |
| **高德 / Anthropic 标准** | `Authorization` | `Bearer` | `Authorization: Bearer <your-key>` |
| **自定义** | `<header-name>` | `<prefix>` 或 `""` | `<header-name>: <prefix> <your-key>` |

## 三、Swagger 试用

应用启动后访问：`http://localhost:8081/swagger-ui.html`

重点分组：

| 分组 | 关键端点 | 说明 |
|---|---|---|
| **AI Agent** | `GET /ai/chat?query=...` | 完整链路对话 |
| **AI Agent** | `POST /api/admin/agents/financeAgent/rebuild` | 重建 financeAgent |
| **MCP 系统管理** | `GET /api/admin/mcp/servers` | 查看所有 MCP server 状态 |
| **MCP 系统管理** | `POST /api/admin/mcp/servers/{name}/reload` | 重连指定 server |
| **FinanceAgent 演示** | `GET /api/finance/demo/stock/600519` | **一键查个股** |
| **FinanceAgent 演示** | `GET /api/finance/demo/market` | **一键查市场** |
| **FinanceAgent 演示** | `GET /api/finance/demo/status` | **查看 financeAgent 健康度** |

## 四、curl 速查

```bash
# ===== 健康检查 =====
curl http://localhost:8081/actuator/health

# ===== MCP server 状态 =====
curl -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers

# ===== financeAgent 健康度 =====
curl -H "Authorization: Bearer <token>" \
     http://localhost:8081/api/finance/demo/status

# ===== financeAgent 试用 =====
curl -H "Authorization: Bearer <token>" \
     "http://localhost:8081/api/finance/demo/stock/600519"

curl -H "Authorization: Bearer <token>" \
     "http://localhost:8081/api/finance/demo/market"

# ===== MCP server 热重启 =====
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers/fuyao-a-share/reload

# ===== 重建 financeAgent（reload 后必做）=====
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/agents/financeAgent/rebuild

# ===== Prometheus 指标 =====
curl http://localhost:8081/actuator/prometheus | grep mcp_
```

## 五、调优指南

### 5.1 加速 MCP 连接（连接池）

超时是单个 server 的字段，改数据库记录即可（管理页保存后自动重连）：

| 字段 | 含义 | 默认 |
|---|---|---|
| `connect_timeout_ms` | 连接超时 | 10000 |
| `request_timeout_ms` | 单次工具调用超时 | 30000 |

```sql
-- 例：把 fuyao-a-share 的连接/请求超时调大
UPDATE mcp_servers SET connect_timeout_ms = 5000, request_timeout_ms = 60000
WHERE name = 'fuyao-a-share' AND deleted = 0;
```

### 5.2 限制 financeAgent 的工具集

只让 financeAgent 看到 a-share 工具，不暴露 fund / meta：

```yaml
llm:
  agents:
    financeAgent:
      # 不写这一行 = 全部工具可用；写了 = 工具白名单
      tools:
        - fuyao-a-share__get_stock_quote
        - fuyao-a-share__get_kline
        # 不含 fuyao-fund__* / fuyao-meta__*
```

### 5.3 让 financeAgent 更准（路由示例 + RAG）

```yaml
llm:
  agents:
    financeAgent:
      route-example: |
        # 越具体越好，few-shot 直接喂给意图识别 LLM
        贵州茅台 600519 最新价=>fuyao-a-share__get_stock_quote
        茅台 K 线=>fuyao-a-share__get_kline
        005827 易方达蓝筹精选 单位净值=>fuyao-fund__get_fund_info
        上证指数 000001 当前点位=>fuyao-a-share-index__get_index_quote
        今天市场整体行情=>fuyao-meta__get_market_overview
      rag-metadata:
        knowledge-bases: [finance-glossary, annual-reports]
        description: 包含金融术语词典与上市公司年报，可补充金融术语解释与公司基本面
```

效果：意图识别 LLM 收到 system prompt 时会看到：
```
- financeAgent: 金融数据分析师... [RAG:知识库=[finance-glossary, annual-reports]说明=包含金融术语词典...]
```
→ "什么是市盈率" 这种问题也会路由到 financeAgent（因为 RAG 元数据匹配）。

### 5.4 监控 + 告警

**Prometheus 抓取配置**：
```yaml
scrape_configs:
  - job_name: 'llmai'
    metrics_path: '/actuator/prometheus'
    static_configs:
      - targets: ['<your-app-host>:8081']
```

**关键告警规则**：
```yaml
groups:
  - name: mcp
    rules:
      - alert: MCPServerConnectFailure
        expr: increase(mcp_server_connect_count{result="failure"}[5m]) > 0
        annotations:
          summary: "MCP server {{ $labels.server }} 连接失败"

      - alert: MCPToolCallHighLatency
        expr: histogram_quantile(0.95, sum(rate(mcp_tool_call_duration_seconds_bucket{outcome="success"}[5m])) by (le, server, tool)) > 5
        annotations:
          summary: "MCP 工具 {{ $labels.tool }} P95 耗时 > 5s"

      - alert: MCPToolCallHighErrorRate
        expr: sum(rate(mcp_tool_call_count{outcome=~"tool_error|failure"}[5m])) by (server)
              / sum(rate(mcp_tool_call_count[5m])) by (server) > 0.1
        annotations:
          summary: "MCP server {{ $labels.server }} 错误率 > 10%"
```

## 六、常见问题（FAQ）

### Q1：启动后日志看不到 MCP 连接成功？

**检查**：
1. 环境变量 `FUYAO_API_KEY` 是否设置？
   ```bash
   echo $FUYAO_API_KEY   # 应输出非空
   ```
2. 网络能否访问 fuyao？
   ```bash
   curl -I https://fuyao.aicubes.cn/mcp/a-share
   ```
3. yml 里 `enabled: true` 是否设置？
4. 看日志里的具体错误（搜索 `❌ MCP [fuyao-`）

### Q2：financeAgent 已注册但 LLM 不调 MCP 工具？

**检查**：
1. 路由是否正确？看 Swagger 的 `/api/finance/demo/status` 是否显示 tools 列表非空
2. yml 里 `llm.agents.financeAgent.tools` 是否写了具体工具名（写了就只看到那些，没写就看到所有）
3. 跑一次 `/ai/chat?query=查贵州茅台股价`，看日志里 `🎯 意图: ... → 目标Agent: financeAgent` 是否出现

### Q3：MCP server 改了工具列表，怎么生效？

```bash
# 1. 重连 MCP server
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers/fuyao-a-share/reload

# 2. 重建 financeAgent 让新工具生效
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/agents/financeAgent/rebuild
```

### Q4：怎么加一个新的 MCP server？

**推荐：管理页 / API 新增（写入数据库 mcp_servers 表，立即生效，无需重启）**：

```bash
curl -X POST -H "Authorization: Bearer <admin-token>" \
     -H "Content-Type: application/json" \
     -d '{"name":"my-custom-mcp","enabled":true,
          "transport_type":"http","url":"https://my-mcp.example.com/mcp",
          "api_key":"<密钥>","auth_header":"X-api-key","auth_prefix":"",
          "allowed_agents":[]}' \
     http://localhost:8081/api/admin/mcp/servers
```

保存后后端自动重连并注册工具。`api_key` 入库前用 `AesCipher` 加密（密文列 `api_key_cipher`），
出参只回显 `api_key_configured` / `api_key_masked`，不回显明文。

如果只是想让已连接的 server 重新拉工具：
```bash
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers/my-custom-mcp/reload
```

> 不再支持的旧做法：在 `application-*.yml` 写 `llm.mcp-servers`。yml 中的该配置已移除，
> 配置以数据库为唯一来源。

### Q5：怎么关掉某个 MCP server？

**停用（保留配置）**：管理页把 enabled 改 false 保存（写库，自动断开）
**删除（永久移除）**：
```bash
curl -X DELETE -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers/fuyao-a-share
```
删除为逻辑删除（`deleted=1`），同时断开连接并注销其工具。
**临时断开（不重启、改配置保留）**：
```bash
curl -X POST -H "Authorization: Bearer <admin-token>" \
     http://localhost:8081/api/admin/mcp/servers/fuyao-a-share/disconnect
```

### Q6：日志里看到 `Failed to send message: DummyEvent[responseInfo=...]`

这是 MCP SDK 在 JDK HttpClient 上偶尔的 transient 错误，不影响业务（连接已重试）。可忽略，或升级到 0.19+ 看是否解决。

### Q7：怎么完全禁用 MCP？

把 `mcp_servers` 表里的记录全部停用或删除即可（管理页操作，或
`DELETE FROM mcp_servers WHERE ...` 逻辑删除），启动时加载到 0 个 server，MCP 模块零开销。

## 七、性能基准（参考值）

在**单实例 + JDK 21 + fuyao** 上的粗略数据：

| 操作 | 平均耗时 | 备注 |
|---|---|---|
| 启动连接 4 个 MCP server | 1-3s | 并行握手 |
| 列出工具（每个 server）| 100-300ms | 首次握手后缓存 |
| 单次工具调用 | 200-800ms | 取决于 fuyao 后端 |
| financeAgent 重建 | < 100ms | 内存操作，不联网 |

如果你的 LLM 模型推理很慢（比如 5s+），MCP 工具调用占比 < 10%，基本不会成为瓶颈。

## 八、参考资料

- [MCP_ARCHITECTURE.md](./MCP_ARCHITECTURE.md) —— 架构图与数据流向
- [MCP_INTEGRATION_GUIDE.md](./MCP_INTEGRATION_GUIDE.md) —— 第三方 MCP 服务对接指南（高德 / 自建 / 任何标准 MCP server）
- [MCP_TROUBLESHOOTING.md](./MCP_TROUBLESHOOTING.md) —— 启动错误实战排错手册（基于 fuyao 接入 6 个真实错误）
- [MCP Java SDK](https://github.com/modelcontextprotocol/java-sdk) —— 官方 SDK
- [MCP 协议规范](https://spec.modelcontextprotocol.io/) —— JSON-RPC over Streamable HTTP
- [MCP Server 列表](https://github.com/modelcontextprotocol/servers) —— 社区提供的 server 示例
