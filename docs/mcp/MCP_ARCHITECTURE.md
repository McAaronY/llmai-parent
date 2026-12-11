# MCP 架构文档

> 本文档描述项目接入 **Model Context Protocol (MCP)** 后的整体架构与数据流向。
> 配套文档：[README_MCP.md](./README_MCP.md)（部署 / 配置 / 调优）。

## 一、整体架构总览

```
                                ┌────────────────────────────────────┐
                                │           用户 / Bot / API         │
                                └──────────────┬─────────────────────┘
                                               │ HTTP / WebSocket
                                               ▼
   ┌─────────────────────────────────────────────────────────────────────┐
   │  app (Spring Boot 4.1)                                              │
   │                                                                     │
   │  ┌──────────────────┐  ┌──────────────────┐  ┌──────────────────┐  │
   │  │ AiRouterController│  │ McpAdminController│  │ FinanceDemoCtrl  │  │
   │  │ /ai/chat          │  │ /api/admin/mcp/*  │  │ /api/finance/demo│  │
   │  └────────┬─────────┘  └────────┬─────────┘  └────────┬─────────┘  │
   │           │                     │                     │            │
   │           ▼                     ▼                     ▼            │
   │  ┌──────────────────────────────────────────────────────────────┐  │
   │  │       AiConversationService（完整链路编排）                  │  │
   │  │  IntentRouter → AgentRegistry → Agent → ToolFactory          │  │
   │  └─────┬───────────────────────────────┬────────────────────────┘  │
   │        │                               │                           │
   │  ┌─────▼─────────┐               ┌─────▼──────────────────────┐  │
   │  │ IntentRouter  │               │ llmai-agent 模块            │  │
   │  │ (routerAgent) │               │ - AgentRegistry             │  │
   │  │ 选目标 Agent  │               │ - ToolFactory (核心)        │  │
   │  └───────────────┘               │ - FinanceAgentBootstrap     │  │
   │                                  │ - McpClientManager ──────┐  │  │
   │                                  └──────────────────────────┼──┘  │
   │                                                             │      │
   └─────────────────────────────────────────────────────────────┼──────┘
                                                                 │ MCP
                          ┌──────────────────────────────────────┼──────┐
                          │  McpClientManager (Streamable HTTP)  │      │
                          │  - 启动时 listTools → 注册到 ToolFac │      │
                          │  - 调用时透传到 tools/call           │      │
                          │  - Micrometer 埋点                   │      │
                          └──────────────────────┬───────────────┘      │
                                                 │ JSON-RPC over HTTP   │
                                                 ▼                      │
   ┌──────────────────────────────────────────────────────────────────┐  │
   │  远程 MCP Servers（fuyao 等第三方）                              │  │
   │  - fuyao-a-share    https://fuyao.aicubes.cn/mcp/a-share        │  │
   │  - fuyao-a-share-index                                          │  │
   │  - fuyao-fund                                                   │  │
   │  - fuyao-meta                                                   │  │
   └──────────────────────────────────────────────────────────────────┘  │
                                                                      │
                          ┌───────────────────────────────────────────┘
                          ▼
                ┌──────────────────────┐
                │ /actuator/prometheus │
                │ Micrometer 埋点       │
                └──────────────────────┘
```

## 二、核心组件

### 2.1 `McpClientManager`（`llmai-agent` 模块）

| 职责 | 说明 |
|---|---|
| **启动** | 遍历运行时 MCP 配置（来源：表 `mcp_servers`，启动时加载），对每个启用的 server 建立 Streamable HTTP 连接并握手 |
| **工具注册** | 调用 `client.listTools()` → 把每个工具按 `serverName__toolName` 命名注册到 `ToolFactory` |
| **执行转发** | LLM 调用工具 → 透传到 `client.callTool()` → 把 Content 列表拼接成纯文本返回 |
| **热重启** | 提供 `reload(name)` / `reloadAll()` / `disconnect(name)` 方法 |
| **埋点** | 通过 Micrometer 上报连接耗时、调用次数/耗时、工具数（详见下文 §四）|

### 2.2 `ToolFactory`（现有，未改动）

| 职责 | 说明 |
|---|---|
| 工具收口 | 收注解扫描（`@AgentTool`）+ 动态新建 + MCP 注册的工具 |
| LLM 协议转换 | `convertToLlmTools()` 把工具列表转为 OpenAI function calling 格式 |
| 执行 | `invoke()` / `invokeAll()` 反射或闭包调用 |

### 2.3 `FinanceAgentBootstrap`（`llmai-agent` 模块）

| 职责 | 说明 |
|---|---|
| 启动聚合 | 遍历 4 个 fuyao MCP server 已注册的工具，聚合成 `allTools` |
| 配置读取 | 从 `llm.agents.financeAgent.*` yml 读 `desc` / `routeExample` / `ragMetadata` |
| Agent 注册 | 用 `AgentBuilder` 构建 `financeAgent` 并注册到 `AgentRegistry` |
| 热重建 | `rebuild()` 方法可被 admin 接口调用，在 MCP reload 后重新聚合 |

### 2.4 `AgentRegistry.describeAll()`（改造点）

把每个 Agent 的 **RAG 元数据** 拼进 system prompt，让意图识别 LLM 知道：
- Agent 关联了哪些知识库
- 当用户问题涉及相关知识时优先路由

## 三、完整数据流向（用户问"查贵州茅台股价"）

```mermaid
sequenceDiagram
    autonumber
    actor U as 用户
    participant C as AiRouterController
    participant CS as AiConversationService
    participant IR as IntentRouter
    participant R as routerAgent LLM
    participant A as financeAgent
    participant L as chatAgent LLM
    participant TF as ToolFactory
    participant M as McpClientManager
    participant S as fuyao MCP server

    U->>C: GET /ai/chat?query=查贵州茅台股价
    C->>CS: ask(query)
    CS->>IR: recognize(query)
    IR->>R: 发送 systemPrompt + 用户问题
    Note over R: systemPrompt 包含<br/>chatAgent/systemAgent/financeAgent 列表<br/>+ financeAgent 的 RAG 元数据
    R-->>IR: 返回 [{targetAgent: financeAgent, ...}]
    IR-->>CS: 路由结果

    CS->>A: financeAgent.handle(query)
    A->>L: 发送 systemPrompt(financeAgent) + 用户问题 + tools
    Note over L: tools = 聚合的 fuyao-a-share__*,<br/>fuyao-fund__*, fuyao-meta__* 等
    L-->>A: 返回 tool_calls: fuyao-a-share__get_stock_quote("600519")

    A->>TF: invoke("fuyao-a-share__get_stock_quote", '{"symbol":"600519"}')
    TF->>M: handler.invoke(argsJson)
    M->>S: POST /mcp/a-share {method: "tools/call", ...}
    S-->>M: 返回行情 JSON
    M-->>TF: 拼接后的纯文本
    TF-->>A: 工具结果
    A->>L: 继续推理（带入工具结果）
    L-->>A: 最终回答"贵州茅台现价 XXX 元..."
    A-->>CS: ConversationAnswer
    CS-->>C: Result<ConversationAnswer>
    C-->>U: JSON 响应
```

## 四、配置层级

```yaml
llm:
  # ① 全局 LLM（既有的）
  base-url: ...
  api-key: ...
  default-model: qwen3.7-plus

  # ② 全局 MCP 鉴权（K 部分新增）
  mcp:
    api-key: ${FUYAO_API_KEY}
    auth-header: X-api-key
    auth-prefix: ""

  # ③ MCP servers 列表：已迁移到数据库表 mcp_servers（管理页/接口维护），
  #    不再写 yml；启动时由 McpServerConfigLoader 从库加载并连接。

  # ④ Agent 配置（financeAgent 专属）
  agents:
    financeAgent:
      desc: ...
      route-example: |
        查茅台=>fuyao-a-share__get_stock_quote
        ...
      rag-metadata:
        knowledge-bases: [finance-glossary, annual-reports]
        description: ...
```

优先级：**server 级配置 > 全局 mcp 配置**。

## 五、安全与权限

| 维度 | 实现 |
|---|---|
| **MCP 鉴权** | 通过自定义 HTTP 头（`X-api-key` / `Authorization`）携带 API Key，由 `McpClientManager.connect()` 通过 `customizeRequest` 注入 |
| **Agent 路由权限** | 每个 MCP server 在 yml 里声明 `allowed-agents`，`ToolFactory.getToolsForAgent()` 做交集过滤 |
| **Admin 接口** | `McpAdminController` / `rebuildFinanceAgent` 落在 `/api/admin/**`，由 `SecurityConfig` 强制 `hasRole("ADMIN")` |
| **Demo 接口** | `FinanceDemoController` 落在 `/api/finance/demo/**`，继承 `/api/**` 鉴权（普通登录即可）|

## 六、可观测性（Micrometer / Prometheus）

| Metric | Type | Tags | 说明 |
|---|---|---|---|
| `mcp_server_connect_count` | Counter | server, result | 连接次数（success/failure）|
| `mcp_server_connect_duration` | Timer | server, result | 连接耗时 |
| `mcp_server_tools` | Gauge | server | 已注册工具数（实时）|
| `mcp_tool_call_count` | Counter | server, tool, outcome | 工具调用次数（success/tool_error/failure）|
| `mcp_tool_call_duration` | Timer | server, tool, outcome | 工具调用耗时 |

暴露端点：`GET /actuator/prometheus`（已在 `application.yml` 配置）。

## 七、扩展指南

### 加一个新 MCP server

1. 调管理接口新增（写入表 `mcp_servers`，api_key 自动 AES 加密）：
   ```bash
   curl -X POST -H "Authorization: Bearer <admin-token>" \
        -H "Content-Type: application/json" \
        -d '{"name":"weather-mcp","enabled":true,"transport_type":"http",
             "url":"https://weather-mcp.example.com/mcp","api_key":"<密钥>",
             "auth_header":"Authorization","auth_prefix":"Bearer",
             "allowed_agents":["chatAgent"]}' \
        http://localhost:8081/api/admin/mcp/servers
   ```
   （不再在 `application-*.yml` 里配 `llm.mcp-servers`，配置以数据库为唯一来源）
2. 保存后后端自动重连；也可再调 `POST /api/admin/mcp/servers/weather-mcp/reload` 手动重连
3. 工具自动注册到 `ToolFactory`，名称形如 `weather-mcp__xxx`

### 让某个 Agent 能用 MCP 工具

在 `llm.agents.<agent>.tools` 里加工具名（或留空 = 全部可用）：
```yaml
llm:
  agents:
    chatAgent:
      tools:
        - weather-mcp__get_weather
        - fuyao-a-share__get_stock_quote
```

或在代码里 `Agent.builder("xxx").tools(List.of("weather-mcp__get_weather")).build()`

### 加一个新 Agent 自动绑定 MCP 工具

参考 `FinanceAgentBootstrap`，写一个 `MyAgentBootstrap`：
```java
@Component
@RequiredArgsConstructor
public class MyAgentBootstrap {
    private final McpClientManager mcp;
    private final AgentRegistry registry;

    @PostConstruct
    public void init() {
        List<String> tools = new ArrayList<>(mcp.toolsOf("weather-mcp"));
        Agent a = Agent.builder("weatherAgent")
                .description("天气查询助手")
                .tools(tools)
                .build();
        registry.register(a);
    }
}
```
