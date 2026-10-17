
# AGENT+BOT+BLOG+Bot 多模块项目

## 开发注意事项

1. 保证每一次修改代码必须要正常运行
2. 编写的代码进行通俗易懂，不需要使用特殊的技巧
3. 系统的功能能需要根据开发环境和依赖进行实现，如果实现不可需提供用户
4. 每一个功能开发必须要有关键的日志和测试用例，并且测试用例必须通过
5. 必须要根据项目的架构进行开发代码
6. 编写完的啊批,需要在swagger-ui进行合理分组
7. 每一接口功能，都需要生成一个前端的开发需求文档，放到 docs/frontend 目录中
8. 测试完，需要关闭端口，无论是你自己还是用户
9. 编写代码时不能产生无用文件和垃圾文件，保证代码库的简洁和干净
   - 禁止留下备份/临时文件（如 `*.bak`、`*.tmp`、`~`、`.swp`）
   - 禁止把编译产物（`.class`/`jar`）、OS 系统文件（如 `.DS_Store`）、调试日志、一次性脚本提交进仓库；确需本地产物时先加入 `.gitignore`
   - 开发过程中产生的无用文件必须即时清理，任务完成前确认工作区无多余文件

---
###  禁止事项
1. 不能在系统中安装其软件,如果需要安装必须需要问题用户是否可以
2. 不能读取开发目录以外的目录,以及和项目无关的信息
3. 不能上传用户的敏感数据,特别是发布的环境变量参数


## 6. 接口响应统一规范（强制）

> 本规范从 2025-09 起强制执行。所有 **HTTP REST 接口** 的响应体必须符合
> 以下结构；不遵守的 PR 会被退回。

### 6.1 响应体三段式

```json
{
  "code":    200,
  "message": "ok",
  "data":    { ... }   // 业务数据；失败时为 null
}
```

| 字段     | 类型    | 必填 | 说明                                                                       |
|----------|---------|------|----------------------------------------------------------------------------|
| `code`   | int     | ✅   | 业务状态码：`200`=成功；`4xx`=业务错误；`5xx`=系统错误                     |
| `message`| string  | ✅   | 人类可读提示。成功时通常为 `"ok"`；失败时为错误描述                        |
| `data`   | object  | ✖    | 业务载荷。失败时统一为 `null`（**保留 key，值为 null**，不省略整个字段）  |

**HTTP 状态码**：除 `401/403/404/500` 等网关级错误由框架直接返回外，业务错误
**HTTP 状态恒为 200**，真正的错误码由 `code` 字段表达（与 Go 版前端兼容约定）。

### 6.2 后端实现（必须）

后端只允许通过 `com.yangyun.llmai.common.web.Resp` 工厂方法构造响应，
**禁止**在 Controller / Service 里直接 `new HashMap<>()` 然后 put `"code"`。

```java
// ✅ 推荐
return Resp.ok(user);                       // 成功 + data
return Resp.okMsg("保存成功");              // 成功 + 仅 message
return Resp.err(400, "参数不合法");         // 业务错误
return Resp.ok(Map.of("list", rows, "total", total));  // data 内嵌结构

// ❌ 禁止
return Map.of("code", 200, "data", user);
return new Result<>(200, "ok", user);       // 包内可见，外部应走 Resp
```

### 6.3 Controller 写法（必须）

```java
// ✅ Controller 方法直接返回 Result<T>，泛型尽量具体（不要 Result<Object>）
@GetMapping("/users/{id}")
public Result<UserDto> getUser(@PathVariable Long id) {
    UserDto u = userService.findById(id);
    if (u == null) return Resp.err(404, "用户不存在");
    return Resp.ok(u);
}
```

- **不要**二次包装：Service 返回的 `Result<T>` 直接 return，不要再 `Resp.of("code", 200, "data", result)`。
- **不要**用 `Result<Object>` / `Map<String, Object>` 当返回类型 — 让 Swagger / 静态分析
  失去类型保护。

### 6.4 Service 层（建议）

业务 Service 方法同样返回 `Result<T>`，这样：

1. Controller 不必关心 code/message 拼装；
2. Service 异常 → 抛 `BusinessException(code, msg)`，由 `GlobalExceptionHandler` 统一转 `Result.err(...)`；
3. 单元测试可直接断言 `result.getCode()` / `result.getData()`。

```java
public Result<UserDto> findById(Long id) {
    UserEntity e = userMapper.selectById(id);
    if (e == null) throw new BusinessException(404, "用户不存在");
    return Resp.ok(UserDto.from(e));
}
```

### 6.5 异常处理（自动）

- 业务异常 → 抛 `BusinessException(code, msg)`，`GlobalExceptionHandler` 捕获并转 `Result.err(...)`。
- 校验失败 → `@Valid` 抛 `MethodArgumentNotValidException` → 自动 `400 + 校验消息`。
- 兜底异常 → 任意 `Exception` → `500 + "服务器内部错误"`（已记 ERROR 日志）。

**不要**在 Controller 里 `try/catch` 后 `return Resp.err(...)` — 抛异常更干净。

### 6.6 不适用本规范的范围

以下场景**不**走统一 `Result` 结构，保持原有协议：

| 场景                                | 原因                                     |
|-------------------------------------|------------------------------------------|
| WebSocket 消息（`/public/ws`）      | 协议本身是 `type/from/payload` 三段式    |
| Telegram Webhook（`/public/hook`）  | 固定 `{"code":200,"data":{"status":"ok"}}`（仍然符合本规范，方便复用） |
| 文件下载 / SSE / 二进制流           | 由 `produces` 决定，不能套 JSON 包装     |
| SpringDoc / Actuator 自身接口       | 由框架管理                                |

### 6.7 前端解析路径（必须稳定）

前端统一从 `code` 判业务结果，从 `data` 取业务字段：

```js
const res = await fetch('/api/foo');
const body = await res.json();      // { code, message, data }
if (body.code === 200) {            // 业务成功
    use(body.data);
} else {
    toast.error(body.message);
}
```

**禁止前端依赖顶层自定义字段**（如 `output` / `result` / `cpus` / `memInfo`）。
所有业务字段必须在 `data` 下：

| 旧字段（已废弃）                     | 新位置                    |
|--------------------------------------|---------------------------|
| `body.users`                         | `body.data.users`         |
| `body.result`                        | `body.data.result`        |
| `body.output`                        | `body.data.output`        |
| `body.cpus` / `body.memInfo`         | `body.data.cpus` / `body.data.memInfo` |
| `body.files`                         | `body.data.files`         |
| `body.token` / `body.expires` / `body.role` | `body.data.token` / `body.data.expires` / `body.data.role` |

### 6.8 工具类参考

- `com.yangyun.llmai.common.web.Result<T>` — 强类型响应体（包内构造，外部请用 Resp）
- `com.yangyun.llmai.common.web.Resp` — Controller/Service 用的工厂方法
- `com.yangyun.llmai.common.web.BusinessException` — 业务异常
- `com.yangyun.llmai.common.web.GlobalExceptionHandler` — 全局异常兜底

### 6.9 历史 Map 风格（仅供迁移期参考，新代码禁止使用）

`Resp.of(...)` / `Resp.of("code", 200, "key", value)` 等旧 API 仍保留为 `@Deprecated`，
仅供 `BotAdminService.RespMap` 等老内部代码平滑迁移使用；**新代码一律用
`Resp.ok(...)` / `Resp.okMsg(...)` / `Resp.err(...)`**。
