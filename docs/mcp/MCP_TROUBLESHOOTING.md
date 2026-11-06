# MCP 接入实战排错手册

> 记录 2026-09 期间接入 **fuyao（https://fuyao.aicubes.cn）** MCP 服务时
> 实际踩过的 6 个连续错误。每个错误都包含**现象、排查路径、根因、教训**四段。
>
> 适用场景：项目 `McpClientManager`（基于 `mcp-bom 0.18.4` + Spring Boot 4.1）
> 接入**任何** MCP server 时启动失败，按本文对号入座。

---

## 错误一览（按时间顺序）

| # | 错误信息 | 根因 | 当前状态 |
|---|----------|------|----------|
| 1 | `Class doesn't contain a matching constructor for autowiring` | 多个 public 构造器让 Spring 无法决定 | ✅ 已修复 |
| 2 | `Invalid SSE response. Status code: 301 Line: <html>` | 选错 transport（用了 Streamable HTTP） | ✅ 已修复 |
| 3 | `Invalid SSE response. Status code: 200 Line: <!doctype html>` | 选错 transport（用了旧版 HTTP+SSE） | ✅ 已修复 |
| 4 | `endpoint must be a non-empty String` | SDK builder endpoint="" 触发了 `Assert.hasText` | ✅ 已修复 |
| 5 | `Invalid SSE response. Status code: 301 Line: <html>`（reconnect 错误） | SDK 默认 `endpoint="/mcp"` 丢 URL 子路径 | ✅ 已修复 |
| 6 | `Invalid SSE response. Status code: 405 Line: {"error":"SSE protocol is Unsupported"}` | 服务端不支持 SSE 长连接 | ✅ 已修复（自动降级） |
| 附 1 | `Failed to bind properties under 'hub.oauth.enabled' to boolean` | YAML 空值赋给 `boolean` 基本类型 | ✅ 已修复 |

---

## 错误 1：Spring 构造器自动注入失败

### 1.1 现象

启动 `app` 时：

```
***************************
APPLICATION FAILED TO START
***************************
Parameter 0 of constructor in com.yangyun.llmai.ai.mcp.McpClientManager
required a bean of type 'com.yangyun.llmai.ai.mcp.McpProperties'
that could not be found.
```

IDE 同时报：`Class doesn't contain a matching constructor for autowering`

### 1.2 排查

```bash
# 1. 确认源文件被改动过
cat llmai-agent/src/main/java/com/yangyun/llmai/ai/mcp/McpClientManager.java | grep -c "public McpClientManager"
```

输出 >1 = 存在多个 `public` 构造器。

### 1.3 根因

类里有 3 个 `public` 构造器：

```java
public McpClientManager(McpProperties, ToolFactory, ObjectProvider<MeterRegistry>)
public McpClientManager(McpProperties, ToolFactory, MeterRegistry)              // 测试用
public McpClientManager(McpProperties, ToolFactory)                            // 测试用
```

Spring 自动注入时，**无法决定用哪个构造器**——它会把每个 public 构造器都当成候选，
而测试构造器里 `MeterRegistry` 不一定能在生产环境被装配，导致歧义。

### 1.4 修复

```java
@Autowired                                                              // ← 显式标记
public McpClientManager(McpProperties properties,
                        ToolFactory toolFactory,
                        ObjectProvider<MeterRegistry> meterRegistryProvider) {
    this.properties = properties;
    this.toolFactory = toolFactory;
    this.meterRegistry = meterRegistryProvider.getIfAvailable();
}

// 测试用，包内可见（不是 public！）
McpClientManager(McpProperties properties,
                 ToolFactory toolFactory,
                 MeterRegistry meterRegistry) { ... }

McpClientManager(McpProperties properties,
                 ToolFactory toolFactory) { ... }
```

### 1.5 教训

> **Spring 注入类只能保留 1 个 `public` 构造器**。
> 测试构造器要么用 `@Autowired(required=false)` 标注，要么改成包内可见。

---

## 错误 2：选错 transport —— Streamable HTTP vs HTTP+SSE

### 2.1 现象

启动时报：

```
io.modelcontextprotocol.spec.McpTransportException: Invalid SSE response.
Status code: 301 Line: <html>
    at io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport.lambda$sendMessage$28(...)
```

### 2.2 排查

第一直觉以为是 SDK bug。先用 curl 探一下服务端：

```bash
curl -i -X POST https://fuyao.aicubes.cn/mcp/a-share \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize",
       "params":{"protocolVersion":"2024-11-05","capabilities":{},
                 "clientInfo":{"name":"probe","version":"1.0"}}}'
```

返回：

```json
{"id":1,"result":{"serverInfo":{"name":"fuyao-a-share-mcp","version":"1.0.0"},
                  "protocolVersion":"2024-11-05"},...}
```

服务端用的是 **`2024-11-05` 协议**——**HTTP+SSE**（旧版）。
我们用的是 `HttpClientStreamableHttpTransport`（新版 Streamable HTTP）——协议不匹配。

### 2.3 修复（第一次）

把 transport 换成旧版 `HttpClientSseClientTransport`：

```java
// before
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport.builder(...)...

// after
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
HttpClientSseClientTransport transport = HttpClientSseClientTransport.builder(...)...
```

### 2.4 教训

> **先 curl 探测服务端协议版本再选 transport**，不要凭直觉或 SDK 默认值。

---

## 错误 3：HTTP+SSE 传输也不对 —— 服务端关闭了 SSE 通道

### 3.1 现象

换 transport 后启动报：

```
io.modelcontextprotocol.spec.McpTransportException: Invalid SSE response.
Status code: 200 Line: <!doctype html>
    at io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport.lambda$sendMessage$28(...)
```

不对！怎么还是 Streamable HTTP 的报错？仔细看堆栈：**这是上一次错误的缓存日志**，
新错误其实是 SSE transport 的 `SSE stream observed an error`。

### 3.2 排查

用 curl 模拟 HTTP+SSE 客户端的 GET 请求：

```bash
curl -i -X GET https://fuyao.aicubes.cn/mcp/a-share \
  -H "Accept: text/event-stream" --max-redirs 0
```

返回 200，但 `Content-Type: text/html`，body 是 Docusaurus 文档站首页：

```html
<!doctype html>
<html lang="zh-Hans" dir="ltr"...>
<meta name="description" content="同花顺金融数据 API：让 Agent 直接调用...">
```

**所有 GET 路径**（`/mcp/a-share`、`/mcp/a-share/sse`、`/mcp/a-share/messages`...）
都被 CDN fall-through 到**同一个文档站首页**（`ETag: 6a82cae2-1563`）。

但 POST 同 URL 是 200 + 正常 JSON-RPC 响应。

### 3.3 根因

fuyao 服务端**只接受 JSON-RPC over POST**，GET 请求都会被 CDN fall-through。
所以"旧版 HTTP+SSE 协议"也不行。

### 3.4 修复（第二次）

回退到 `HttpClientStreamableHttpTransport`，加 `.openConnectionOnStartup(false)`：

```java
HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder(cfg.getUrl())
                .openConnectionOnStartup(false)     // ← 不主动建 SSE
                .customizeRequest(...)
                .build();
```

### 3.5 教训

> **CDN/网关的"所有 GET 路径都返回同一 HTML"是典型 fall-through 行为**，
> 不代表服务端真的返回了那个 HTML。要看响应头里的 `ETag` / `Content-Type`，
> 多路径返回相同的 ETag = 同一个 fallback 页面。

---

## 错误 4：endpoint 不能为空字符串

### 4.1 现象

```
java.lang.IllegalArgumentException: endpoint must be a non-empty String
    at io.modelcontextprotocol.util.Assert.hasText(Assert.java:60)
    at io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport$Builder.endpoint(...)
    at com.yangyun.llmai.ai.mcp.McpClientManager.connect(McpClientManager.java:207)
```

### 4.2 根因

我想用 `.endpoint("")` 让 SDK `Utils.resolveUri` 直接返回 baseUri（绕过 `/mcp` 子路径拼接）。
但 SDK 的 builder endpoint() 方法用了 `Assert.hasText`，**空字符串**也会校验失败。

### 4.3 修复

把 endpoint 设成与 baseUri 完全相同的**绝对 URL**：

```java
.endpoint(cfg.getUrl())
// 而不是
.endpoint("")
```

原因：SDK 内部会校验"绝对 endpoint URL 必须与 baseUri 同 host"，
通过后 `URI.resolve()` 直接原样返回，不会被 `/mcp` 替换。

### 4.4 教训

> **SDK 的 `Assert.hasText` 跟 `Assert.hasLength` 行为不同**，前者把空字符串视为非法。
> 改 SDK 默认值前，先看 SDK 源码里的校验函数。

---

## 错误 5：SDK 默认 endpoint="/mcp" 丢子路径（核心 bug）

### 5.1 现象

错误 4 修了之后，又回到错误 2 的 `Status code: 301`：

```
io.modelcontextprotocol.spec.McpTransportException: Invalid SSE response.
Status code: 301 Line: <html>
    at io.modelcontextprotocol.client.transport.ResponseSubscribers$SseLineSubscriber.hookOnNext(ResponseSubscribers.java:284)
```

### 5.2 排查路径（一步步挖）

#### 步骤 1：用 javap 反编译 SDK

```bash
javap -p -c HttpClientStreamableHttpTransport\$Builder.class | head -20
```

发现 Builder 构造函数里：

```java
this.endpoint = "/mcp";        // ★  SDK 默认 endpoint
```

#### 步骤 2：模拟 `Utils.resolveUri` 行为

写个 Java 小程序：

```java
URI baseUri = URI.create("https://fuyao.aicubes.cn/mcp/a-share");
URI result = baseUri.resolve("/mcp");
// 输出：https://fuyao.aicubes.cn/mcp   ← 子路径 /a-share 被丢掉了！
```

#### 步骤 3：用 curl 验证

```bash
curl -i -X GET https://fuyao.aicubes.cn/mcp --max-redirs 0
# HTTP/1.1 301 Moved Permanently
# Location: http://fuyao.aicubes.cn/mcp/
# <html><head><title>301 Moved Permanently</title>...
```

**完整链路**：

1. SDK 在 `sendMessage` 后**强制 reconnect**（因为服务端返回了 `Mcp-Session-Id`）
2. reconnect 发 GET 请求，URI = `baseUri.resolve("/mcp")` = `https://fuyao.aicubes.cn/mcp`
3. CDN 对 `/mcp` 返回 301 + `<html>`，跳转到 `/mcp/`（文档站）
4. SDK 把这个 301 响应交给 `SseLineSubscriber`
5. SseLineSubscriber 看到 body 第一行 `<html>`，判定为非法 SSE 帧 → 抛错

### 5.3 修复

```java
.endpoint(cfg.getUrl())    // ← 把 endpoint 设成与 baseUri 完全相同的 URL
```

验证 `URI.resolve` 行为：

```java
URI.resolve("https://fuyao.aicubes.cn/mcp/a-share")
// 输出：https://fuyao.aicubes.cn/mcp/a-share  ✓ 子路径保留
```

### 5.4 教训（最重要）

> **SDK 默认值是"假设典型场景"的，未必适合实际**。这次踩的就是 SDK 默认 `endpoint="/mcp"`，但我们的 MCP endpoint 不是 `/mcp` 而是 `/mcp/<server-name>`。
> 遇到协议类错误时，**先反编译 SDK 看默认值**，再写小程序模拟关键 API 的行为（特别是 `URI.resolve()` 这种"看着简单但有坑"的）。

---

## 错误 6：服务端不支持 SSE 长连接通道

### 6.1 现象

错误 5 修了之后，启动能看到 `Server response with Protocol: 2024-11-05 ...` 说明握手成功，
但 reconnect 阶段又报错：

```
io.modelcontextprotocol.spec.McpTransportException: Invalid SSE response.
Status code: 405 Line: {"id":"d80b538f-...","error":{"message":"Route and protocol analysis
failed: SSE protocol is Unsupported","code":-32601}}
```

### 6.2 排查

服务端用 curl 测 GET `/mcp/a-share`：

```bash
curl -i -X GET https://fuyao.aicubes.cn/mcp/a-share \
  -H "Accept: text/event-stream" --max-redirs 0
```

返回：

```
HTTP/1.1 405 Method Not Allowed
Content-Type: application/json
{"id":"...","error":{"message":"Route and protocol analysis failed: SSE protocol is Unsupported","code":-32601}}
```

**GET 被拒**：服务端明确说不支持 SSE 协议。但 POST 同 URL 正常。

### 6.3 根因

fuyao 是 **Streamable HTTP 服务端 + 关闭了 SSE 长连接** 的实现。
MCP 规范允许服务端选择**只支持一次性 POST 响应**而不开 SSE 通道。

但 SDK 设计假设是"流式服务"，拿到 `Mcp-Session-Id` 后会**强制 reconnect GET SSE**，
而我们的服务端不支持这个通道，于是报错。

### 6.4 修复

**SDK 不提供"完全禁用 reconnect"的开关**。我们在业务层做兜底：

```java
try {
    client.initialize();
} catch (Exception initEx) {
    if (isIgnorableSseReconnectError(initEx)) {
        log.warn("⚠ MCP [{}] initialize 阶段 SSE reconnect 失败（服务端仅支持 POST），" +
                "但握手已完成、协议已协商，继续使用 session", serverName);
        // 不 throw，让下面的 listTools() / callTool() 继续走 POST 通道
    } else {
        throw initEx;  // 真正的协议握手失败还是往上抛
    }
}
clients.put(serverName, client);
List<McpSchema.Tool> remoteTools = client.listTools().tools();   // ← POST 通道可用
// ... 注册工具

private static boolean isIgnorableSseReconnectError(Throwable t) {
    Throwable cur = t;
    for (int i = 0; i < 8 && cur != null; i++, cur = cur.getCause()) {
        String msg = cur.getMessage();
        if (msg == null) continue;
        if (msg.contains("Invalid SSE response")
                || msg.contains("SSE protocol is Unsupported")) {
            return true;
        }
    }
    return false;
}
```

### 6.5 教训

> **不要相信 SDK 设计假设一定符合实际场景**。当 SDK 行为与现实冲突时：
>
> 1. 先确认是不是 SDK 的设计假设错了（这次就是：SDK 假设所有 MCP server 都支持 SSE 通道）
> 2. 在业务层做兜底，把"不影响功能"的错误降级为 WARN 而不是 ERROR
> 3. 给上游提 Issue，推动 SDK 增加开关

---

## 附录 A：Spring Boot 配置绑定错误

### A.1 现象

```
Failed to bind properties under 'hub.oauth.enabled' to boolean:
    Property: hub.oauth.enabled
    Value: ""
    Origin: class path resource [application-dev.yml] - 38:13
    Reason: failed to convert java.lang.String to boolean (caused by java.lang.IllegalArgumentException:
            A null value cannot be assigned to a primitive type)
```

### A.2 根因

`application-dev.yml` 第 38 行：

```yaml
oauth:
  enabled:    ← 空值，解析为 null
```

Java 类里字段是 `boolean`（基本类型），不能为 null。

### A.3 修复

```yaml
oauth:
  enabled: false    # ← 显式默认值
```

### A.4 教训

> **YAML 不要写空值**。如果需要"可选"，把 Java 字段从 `boolean` 改成 `Boolean`（包装类）。

---

## 附录 B：调试 SDK 字节码的常用命令

```bash
# 1. 找 SDK jar
find ~/.m2/repository/io/modelcontextprotocol -name "*.jar" | grep -v sources

# 2. 解压看类
mkdir -p /tmp/sdk-inspect && cd /tmp/sdk-inspect
unzip -o <jar-file>.jar 'io/modelcontextprotocol/**/*.class'

# 3. 反编译类（看方法签名）
javap -p <ClassName>.class

# 4. 反编译字节码（看具体逻辑）
javap -p -c <ClassName>.class

# 5. 找包含特定字符串的方法
LC_ALL=C grep -al "Invalid SSE response" <ClassName.class>
```

---

## 附录 C：curl 探测 MCP 服务端的 5 个必测命令

```bash
# 1. POST initialize 测协议版本和鉴权
curl -i -X POST <url> \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize",
       "params":{"protocolVersion":"2025-06-18","capabilities":{},
                 "clientInfo":{"name":"probe","version":"1.0"}}}'

# 2. GET 测服务端是否支持 SSE 通道
curl -i -X GET <url> -H "Accept: text/event-stream" --max-redirs 0

# 3. POST initialize + tools/list 测工具列表
SID=$(curl -si -X POST <url> ... | grep -i 'mcp-session-id' | awk '{print $2}' | tr -d '\r')
curl -X POST <url> \
  -H "Mcp-Session-Id: $SID" \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'

# 4. 测鉴权 Header 是否生效
curl -i -X POST <url> \
  -H "Authorization: Bearer xxx" \
  ...

# 5. 测 SDK 默认 endpoint 拼接后真实请求路径
#   把 <url> 替换为 https://host/mcp，看 GET /mcp 返回什么（可能 301 重定向）
curl -i -X GET https://host/mcp --max-redirs 0
```

---

## 附录 D：相关文档索引

- [MCP_ARCHITECTURE.md](./MCP_ARCHITECTURE.md) —— 架构图与数据流向
- [MCP_INTEGRATION_GUIDE.md](./MCP_INTEGRATION_GUIDE.md) —— 第三方 MCP 服务对接指南
- [README_MCP.md](./README_MCP.md) —— 从零部署 + 调优 + 排错
- [TROUBLESHOOTING_BUILD_ERRORS.md](../troubleshooting/TROUBLESHOOTING_BUILD_ERRORS.md) —— 构建错误排查