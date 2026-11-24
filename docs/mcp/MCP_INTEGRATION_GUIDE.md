# 第三方 MCP 服务对接指南

> 本文说明如何把 **任意** 标准 MCP server 对接到本项目（即被 `McpClientManager` 管理、工具被 `ToolFactory` 注册、能被 LLM Agent 调用）。
>
> 适用对象：高德 MCP、官方 MCP example server、各大模型厂商提供的 MCP 网关、自建 MCP server。

---

## 二、TL;DR —— 一份最小可用的接入配置

```yaml
# application-dev.yml
llm:
  mcp:
    api-key: ${YOUR_MCP_API_KEY}               # 通用 key（每个 server 可单独覆盖）
    auth-header: Authorization           # 默认 Header 名
    auth-prefix: Bearer                  # 默认前缀
  mcp-servers:
    # 示例：高德 MCP（Streamable HTTP）
    amap-maps:
      enabled: true
      url: https://mcp.amap.com/sse           # 或 https://mcp.amap.com/mcp，看服务方文档
      api-key: ${AMAP_API_KEY:}               # 可选，覆盖全局 api-key
      allowed-agents: []                      # 空 = 全 Agent 可用；可绑定 [financeAgent]
      request-timeout-ms: 15000               # 可选，默认 15000
      protocol: streamable                    # 可选：streamable | legacy-sse | auto
```

**零代码改动**，重启 Spring Boot 即可生效。

---

## 三、哪些 MCP server 能直接接入？

### 3.1 当前 `McpClientManager` 已验证过的场景

| 服务方 | URL 模式 | 协议 | 备注 |
|--------|----------|------|------|
| **fuyao（同花顺金融数据）** | `https://fuyao.aicubes.cn/mcp/<server>` | Streamable HTTP，只支持一次性 POST/响应（不接受 SSE 长连接） | 已在生产验证；4 个 server 全部跑通 |

### 3.2 理论支持的场景

任何实现以下 MCP 传输协议的都可以接入：

| 协议版本 | 传输 | Java SDK 类 | 当前代码是否开箱即用 |
|----------|------|-------------|----------------------|
| **2025-06-18 / 2025-03-26** | Streamable HTTP（推荐） | `HttpClientStreamableHttpTransport` | ✅ 是（默认，`transport-type: http`） |
| **2024-11-05** | HTTP+SSE（双端点） | `HttpClientSseClientTransport` | ⚠️ 需要切换 transport |
| 任何版本 | stdio（本地子进程） | `StdioClientTransport` | ✅ 是（`transport-type: stdio`） |

### 3.3 高德 MCP（典型示例）

> 高德的 MCP 通常是 **Streamable HTTP（2025-06-18）** 或 **HTTP+SSE（2024-11-05）**，
> 取决于他们接入页面的最新说明。请到 https://lbs.amap.com/api/mcp 或对接文档确认具体协议版本。

对接步骤：

1. 去高德开放平台申请 `AMAP_API_KEY`
2. 拿到 MCP endpoint URL（例如 `https://mcp.amap.com/mcp`）
3. 把上面的 `amap-maps` 块加进 `application-dev.yml`
4. 重启 app，看日志：

```
🔌 开始连接 MCP servers: [amap-maps, fuyao-a-share, ...]
✅ MCP [amap-maps] 连接成功（N 个工具已注册，耗时 XXXms）: [maps_direction, maps_weather, ...]
```

---

## 四、对接前要确认的 4 件事

### 4.1 协议版本

拿到 MCP endpoint URL 后，先用 curl 探测：

```bash
curl -i -X POST <url> \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{
        "protocolVersion":"2025-06-18",
        "capabilities":{},
        "clientInfo":{"name":"probe","version":"1.0"}
      }}'
```

看响应：
- **`200` + JSON-RPC `result.protocolVersion`** → 服务端正常
- **`405`** + `{"error": "SSE protocol is Unsupported"}` → **只支持 POST，不支持 SSE**（fuyao 类型，当前代码兼容）
- **`401` / `403`** → 鉴权问题，检查 API key
- **`404` / 30x 重定向到 HTML** → URL 错了，去服务端文档确认

### 4.2 鉴权方式

| 服务方常见方式 | `auth-header` | `auth-prefix` | `api-key` |
|----------------|---------------|---------------|-----------|
| Bearer Token (OpenAI 风格) | `Authorization` | `Bearer` | `sk-xxx` |
| 自定义 Header | `X-api-key`（高德可能是这个） | `""` | `xxx` |
| 自定义 Header + 前缀 | `X-Token` | `Token` | `xxx` |
| 无鉴权（公开 MCP） | — | — | 留空 |

**配置示例**（每个 server 可独立覆盖全局鉴权）：

```yaml
llm:
  mcp:
    api-key: ${GLOBAL_MCP_KEY}
    auth-header: Authorization
    auth-prefix: Bearer
  mcp-servers:
    # 1. 用全局鉴权
    serverA:
      enabled: true
      url: https://example.com/mcp

    # 2. 自定义 Header
    serverB:
      enabled: true
      url: https://example.com/mcp
      api-key: sk-custom-key-xxx
      auth-header: X-api-key
      auth-prefix: ""             # 不加 "Bearer"

    # 3. 自定义 Header + 自定义前缀
    serverC:
      enabled: true
      url: https://example.com/mcp
      api-key: my-token
      auth-header: X-Token
      auth-prefix: "Token "       # 注意末尾空格

    # 4. 完全免鉴权
    serverD:
      enabled: true
      url: https://example.com/mcp
      api-key:
```

### 4.3 工具是否需要 Agent 级别授权

如果某些工具只对特定 Agent 可见（例如 `financeAgent` 才能调用金融工具）：

```yaml
mcp-servers:
  fuyao-fund:
    enabled: true
    url: https://fuyao.aicubes.cn/mcp/fund
    allowed-agents:
      - financeAgent              # 只 financeAgent 能看到/用这些工具
```

留空 `[]` 表示**所有 Agent 都可用**。

Agent 内部绑定具体工具名还要在 `llm.agents.<agent>.tools` 里配置：

```yaml
llm:
  agents:
    financeAgent:
      ...
      tools:
        - fuyao-a-share__get_a_share_prices_snapshot
        - fuyao-fund__get_fund_info
```

### 4.4 性能与超时

```yaml
mcp-servers:
  serverX:
    enabled: true
    url: https://example.com/mcp
    request-timeout-ms: 30000    # 单次工具调用超时，默认 15000ms
    max-response-size: 16777216  # 响应体上限（字节），默认 16MB
```

### 4.5 stdio（本地子进程）传输

`transport-type: stdio` 时项目会用 `StdioClientTransport` 拉起本地子进程，通过标准输入输出通信，
适合 `npx @modelcontextprotocol/server-*`、本地 Python/Node 写的 MCP server。

```yaml
llm:
  mcp-servers:
    local-filesystem:
      enabled: true
      transport-type: stdio              # 不写则默认 http
      command: npx                       # 必填：可执行命令
      args:                              # 必填：参数列表（可为空）
        - "-y"
        - "@modelcontextprotocol/server-filesystem"
        - "/tmp"
      env:                               # 可选：附加环境变量（叠加在系统环境变量之上）
        LOG_LEVEL: info
      allowed-agents: []
      request-timeout-ms: 30000
```

| 配置项 | 必填 | 说明 |
|--------|------|------|
| `transport-type` | ✗ | `http`（默认）\| `stdio` |
| `command` | stdio 必填 | 可执行文件名，需在 `PATH` 中或写绝对路径 |
| `args` | stdio 必填 | 启动参数列表 |
| `env` | ✗ | 附加环境变量，SDK 会 `putAll` 到继承的环境变量上 |
| `url` | http 必填 | stdio 模式下忽略 |

**行为说明**

1. `transport-type: stdio` 但缺 `command` / `args` → 只打印一条 WARN 并跳过该 server，**不影响应用启动**；
2. 子进程 stderr 会被转发到应用日志（`MCP [<name>] stderr: ...`），避免管道写满把 MCP server 阻塞；
3. 子进程生命周期跟随应用：`@PreDestroy` / 管理台 `disconnect` 会关闭进程；
4. 管理台接口 `GET /api/admin/mcp/servers` 的 `transportType` / `command` 字段可直接看到当前传输方式。

> 注意：stdio 模式拉起的子进程运行在**应用所在主机**上，容器部署时需确保镜像内已安装 `npx`/`node`/`python` 等命令。
> 完整的用户使用指南（videoAgent 话术、工具清单、错误对照）见 [VIDEO_AGENT_GUIDE.md](./VIDEO_AGENT_GUIDE.md)。

#### 已实测案例：shotcut-mcp（PyPI 1.30.0，uvx 运行）

```yaml
shotcut:
  enabled: true
  transport-type: stdio
  command: /usr/local/bin/uvx
  args: ["--with", "cryptography<50", "shotcut-mcp"]
  env:
    MELT_BIN: /Applications/Shotcut.app/Contents/MacOS/melt
    FFPROBE_BIN: /Applications/Shotcut.app/Contents/MacOS/ffprobe
  request-timeout-ms: 120000
```

实测踩坑（重要）：

1. PyPI 包 1.30.0 与 GitHub main 分支的工具集/环境变量**不一致**：
   - 只有 14 个工具（无 `shotcut_status` / `shotcut_doctor`）；
   - 只认 `MELT_BIN` / `FFPROBE_BIN`，**不读** `SHOTCUT_PATH` / `SHOTCUT_MELT_PATH`；
   - 不配 `MELT_BIN` 时 `render` 报 `melt binary not found: melt`（默认值 `melt` 不在 PATH）。
2. `command` 要写绝对路径：应用由 GUI/IDE 启动时 `PATH` 可能不含 `~/.local/bin` 或 Homebrew 目录。
3. 首次运行 `uvx` 需要解析/下载环境（几秒到几十秒），故把 `request-timeout-ms` 调大；
   离线环境可在 `args` 前置 `--offline`（需缓存已就绪）。
4. 本机实测：640×360/30fps、2 段 2s 素材 + 0.5s 转场 + 字幕，渲染耗时 2.19s、产出 21.8KB mp4；
   验证用例见 `McpStdioShotcutE2ETest`（需 `SHOTCUT_MCP_E2E=1` 等环境变量）。
5. 容器内**不可用**：项目镜像基础层是 `eclipse-temurin:21-jre-alpine`（musl），无 python/uv/Shotcut，
   且 Shotcut 官方 Linux 包依赖 glibc 与图形库；FunctionGraph 1024MB / 60s 超时也支撑不了渲染。
   生产保持该 server 关闭（目前只配在 `application-dev.yml`）。

---

## 五、底层实现：`McpClientManager` 的关键调优点

如果对接新服务时仍然报错，可参考源码里的"3 个关键调优点"：

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/mcp/McpClientManager.java
HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder(cfg.getUrl())
                .endpoint(cfg.getUrl())                                          // 调优 1
                .openConnectionOnStartup(false)                                 // 调优 2
                .supportedProtocolVersions(List.of(
                        "2025-06-18",
                        "2025-03-26",
                        "2024-11-05"))
                .customizeRequest(req -> { /* 鉴权 */ })
                .build();
```

| 调优点 | 作用 | 何时需要改 |
|--------|------|-----------|
| `.endpoint(cfg.getUrl())` | 修复 SDK 默认 `endpoint="/mcp"` 会丢掉 URL 子路径的 bug | 默认保留，**不要**改成空串 |
| `.openConnectionOnStartup(false)` | 不主动建 SSE 长连接 | 默认保留 |
| `.supportedProtocolVersions(...)` | 优先协商最新协议 | 默认保留 |
| 容忍 SSE reconnect 错误 | 部分服务端（如 fuyao）不支持 SSE 通道 | 代码里已加 try-catch 兜底 |

---

## 六、常见错误对照表

### 6.1 启动时报 `endpoint must be a non-empty String`

**原因**：`endpoint("")` 不允许为空值。
**修复**：保持 `endpoint(cfg.getUrl())` 或删掉这行。

### 6.2 启动时报 `Invalid SSE response. Status code: 301 Line: <html>`

**原因**：SDK 默认 `endpoint="/mcp"` 跟 baseUri 拼接后变成 `/mcp`，丢掉了子路径。CDN 把 `/mcp` 重定向到文档站。
**修复**：确保用了 `.endpoint(cfg.getUrl())`。当前代码已修。

### 6.3 启动时报 `Invalid SSE response. Status code: 405 Line: {"error":"SSE protocol is Unsupported"}`

**原因**：服务端**只支持 POST，不支持 GET SSE 通道**（fuyao 类型）。
**现状**：`McpClientManager` 已自动捕获并降级为 WARN，连接继续可用。

### 6.4 工具调用时返回 `McpTransportException: 401 Unauthorized`

**原因**：API key 错了、或过期、或 Header 名不对。
**排查**：
1. 用 curl 直接测一下：`curl -i -X POST <url> -H "<auth-header>: <auth-prefix> <api-key>" ...`
2. 对照响应判断是 key 错、Header 名错、还是服务端另有校验

### 6.5 工具调用时返回 `McpTransportException: timeout`

**原因**：单次调用超过 `request-timeout-ms`。
**修复**：调大该值，或者服务端真的太慢，需要排查服务端性能。

### 6.6 工具列表为空（`activeServers()` 有值，但 `toolsOf()` 是空）

**原因**：服务端 `tools/list` 返回空数组——可能是鉴权没透传，也可能是服务端确实没工具。
**排查**：
```bash
curl -X POST <url> \
  -H "Mcp-Session-Id: <session>" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'
```

### 6.7 启动日志没有 `✅ MCP [xxx] 连接成功`，直接 `❌ MCP [xxx] 连接失败`

**原因**：初始化握手失败（不是 SSE reconnect 失败）。
**排查**：
- 看 `error.message` 第一个非空字段
- 用第 4.1 节 curl 命令对照
- 检查 `url` 是否带尾斜杠（部分服务端对 `/mcp/` vs `/mcp` 区分）

---

## 七、扩展：当前 `McpClientManager` 暂不支持的高级特性

| 特性 | 现状 | 备注 |
|------|------|------|
| **stdio MCP server**（本地进程） | ❌ 不支持 | 需要本地子进程管理，超出 HTTP client 范围 |
| **HTTP+SSE 旧协议（2024-11-05）**| ⚠️ SDK 支持，需改 transport 类型 | 当前默认 Streamable HTTP；如需可改 `HttpClientSseClientTransport` |
| **server-sent events 长连接通知**（服务端主动推送）| ⚠️ SDK 会触发 reconnect GET，服务端不支持会报错并被代码吞掉 | fuyao 场景实测可用；其他 SSE 通道型服务端也能跑 |
| **resume stream**（断线续传）| 默认开启 | 通过 `Last-Event-ID` 头续传；streamable 服务端多数不支持 |
| **OAuth 2.1**（动态获取 access token）| ❌ 不支持 | 需手动实现 OAuth flow 并刷新 token |

如果未来要支持 stdio 或 OAuth，建议把 `McpClientManager` 抽象出 `McpTransport` 接口，
按 `McpServerConfig.protocol` 字段分发到不同 transport 实现。

---

## 八、参考链接

- MCP 规范：https://modelcontextprotocol.io/specification/2025-06-18
- Java SDK GitHub：https://github.com/modelcontextprotocol/java-sdk
- 本项目架构文档：[MCP_ARCHITECTURE.md](./MCP_ARCHITECTURE.md)
- 本项目 MCP 部署/配置：[README_MCP.md](./README_MCP.md)
- 故障排查：[TROUBLESHOOTING_BUILD_ERRORS.md](../troubleshooting/TROUBLESHOOTING_BUILD_ERRORS.md)

---

## 九、FAQ

### Q1：我可以直接对接 Anthropic / OpenAI 官方 MCP 吗？

可以。任何提供 HTTP/SSE MCP 端点的服务方都可以。OpenAI 的 MCP 主要是本地 stdio（Codex / ChatGPT 桌面端），不适合服务端集成。

### Q2：高德 MCP 是收费的吗？

看高德开放平台的现行政策。多数 MCP 服务方按"按调用次数"或"包月"计费，详见各家文档。

### Q3：能不能同时对接 fuyao 和高德？

完全可以。每个 MCP server 在 `mcp-servers:` 下独立一块，配置项独立，可按需启用/禁用。

### Q4：工具名冲突怎么办？

我们的命名规则是 `serverName__remoteToolName`（例如 `fuyao-a-share__get_a_share_prices_snapshot`），
只要 `serverName` 不重名就不会冲突。如果想全局唯一，可在 `McpProperties` 强制要求 `serverName` 唯一。

### Q5：可以动态增删 MCP server（不用重启 app）吗？

可以！`McpClientManager` 暴露了 `reload(name)` 和 `reloadAll()` 方法，
配合 `McpAdminController` 的 `/api/admin/mcp/reload` 接口就能热重启。
未来可扩展为监听配置中心（Nacos / Apollo）的变更自动 reload。