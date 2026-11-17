# 登录会话落 Redis（档 2：服务端可控会话）

## 1. 需求

用户登录成功后，把登录信息保存到 Redis；后续请求以 Redis 会话为准做登录态校验，
从而支持：登出即时失效、改密即时失效、多实例共享登录态、减少每请求的数据库回查。

## 2. 现状问题

| 现状 | 问题 |
|---|---|
| `POST /auth/login` 只签发 JWT，不落库 | 服务端无法感知/注销已签发的 token |
| 每个请求由 `UserExistenceCheckFilter` 查两次 DB（`count(username)` + `passwordVersion`） | 高频接口每请求 2 次查询，放大数据库压力 |
| 无登出接口 | 只能等 2 小时 JWT 自然过期 |
| Redis 已配置但 `DBSIZE=0` | 资源闲置 |

## 3. 功能点

1. **登录写会话**：`/auth/login` 校验通过、签发 JWT 后写入 Redis 会话。
2. **会话校验**：`UserExistenceCheckFilter` 优先按 token 哈希查 Redis 会话；
   存在且 `passwordVersion` 与 token claim 一致 → 放行，不再查 DB。
3. **登出删会话**：新增 `POST /auth/logout`，删除当前 token 对应的会话。
4. **改密清除会话**：`changePassword` 成功后发布 `PasswordChangedEvent`，
   `app` 模块监听并删除该用户全部会话 → 所有旧 token 立即失效。
5. **Redis 故障降级**：Redis 不可用时回退到原有 DB 校验（用户存在性 + `passwordVersion`），
   避免 Redis 抖动导致全站 401。

## 4. Redis 存储设计

key 统一前缀 `llmai:login:`，TTL 与 JWT 有效期一致（`JwtService.EXPIRE_SECONDS` = 7200 秒）。

| key | 类型 | 值 | 说明 |
|---|---|---|---|
| `llmai:login:session:<tokenHash>` | String | `LoginSession`（JSON，带 `@class`） | 单次登录会话 |
| `llmai:login:user:<userId>` | Set | `tokenHash` 集合 | 用户全部会话索引，改密/强制下线用 |

- `tokenHash` = `SHA-256(token)` 十六进制前 32 位；**Redis 不存明文 token**。
- `LoginSession` 字段：`userId`、`username`、`role`、`passwordVersion`、
  `loginAt`、`expiresAt`、`clientIp`、`userAgent`（UA 截断 256 字符）。
- 同一账号允许多端同时在线（索引集合多成员）。

## 5. 校验流程（`UserExistenceCheckFilter`）

```
Bearer JWT 验签通过
  └─ iss != "go-web-server" → 放行（历史 AI token 不受影响）
     └─ user_id / username claim 缺失 → 401 Invalid token claims
        └─ 查 Redis 会话
           ├─ Redis 抛异常 → WARN 日志 + 回退 DB 校验
           │    ├─ DB 不存在 / passwordVersion 不一致 → 401
           │    └─ 通过 → 放行
           ├─ 会话不存在 → 401 Session expired, please login again
           ├─ passwordVersion 不一致 → 401 Password changed, please login again
           └─ 一致 → 放行（0 次 DB 查询）
```

## 6. 降级与失败处理

| 场景 | 行为 |
|---|---|
| 登录时 Redis 写失败 | 记 WARN，**不影响登录成功**（前端照常拿到 token）；后续请求因 Redis 异常走 DB 回退校验 |
| 登出时 Redis 删失败 | 记 WARN，仍返回成功（前端清除本地 token 即可） |
| 改密时 Redis 删失败 | 记 WARN，但 `password_version` 已自增，DB 回退路径同样能拦住旧 token |
| Redis 整体不可用 | 全部请求回退 DB 校验，功能不中断 |

## 7. 上线影响

- **存量 token 会被判 401**：Redis 中无对应会话，用户需重新登录一次。
- 登出后 token 立即失效（此前需等 2 小时）。
- 前端收到 `code=401` 时应清除本地 token 并跳转登录页。

## 8. 测试用例清单

| 用例 | 期望 |
|---|---|
| 登录成功 | `LoginSessionStore.save` 被调用，会话含 userId/username/passwordVersion |
| 会话命中且 pv 一致 | 放行，`UserMapper` 零调用 |
| 会话不存在 | 401，DB 零查询 |
| 会话 pv 与 token 不一致 | 401 |
| Redis 抛连接异常 | 回退 DB 校验，DB 通过则放行 |
| 回退路径下用户已被删除 | 401 |
| 登出 | 删除 session key + 索引成员 |
| 改密事件 | 删除该用户全部 session key 与索引 |
| Redis 不可用时保存/删除 | 不抛异常，记 WARN |