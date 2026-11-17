# Redis 连接超时日志刷屏（`Cannot reconnect ... connection timed out after 10000 ms`）

## 1. 错误现象

`logs/app.log`（2026-11-17 00:01 ~ 14:47）中出现：

```
WARN i.l.core.protocol.ConnectionWatchdog - Cannot reconnect to [redis-11732.crce264.ap-east-1-1.ec2.cloud.redislabs.com/<unresolved>:11732]:
     Failed to resolve 'redis-11732...cloud.redislabs.com' [A(1), AAAA(28)] and
     search domain query for configured domains failed as well:
     [202.96.128.86, 202.96.134.33, 1.1.1.1, 8.8.8.8, 223.5.5.5]
```

以及：

```
Caused by: io.netty.resolver.dns.DnsNameResolverException:
     [8922: /[2001:4860:4860:0:0:0:0:8844]:53] DefaultDnsQuestion(... IN AAAA) failed to send a query '8922' via UDP
```

统计：

| 指标 | 数值 |
|---|---|
| `Cannot reconnect` 总数 | 837 次 |
| 其中 DNS 解析失败 | 800 次（95.6%） |
| 其中 TCP 建连超时 | 37 次（`connection timed out after 10000 ms`） |
| `Failed to resolve` 行数 | 1600 行 |
| 重连成功 | 8 次 |
| 失败间隔 | 约 17~18 分钟一轮 |

业务侧没有报错（当时 Redis 无任何读写：`DBSIZE=0`，Bot 数量 0，语义记忆走内存），日志全是 Lettuce 后台 `ConnectionWatchdog` 重连。

## 2. 原因分析

### 2.1 主因：本机 DNS 配置错误

`/etc/resolv.conf`（macOS，实际由系统 DNS 配置生成）：

```
search 202.96.128.86 202.96.134.33 1.1.1.1 8.8.8.8 223.5.5.5
nameserver 8.8.8.8
```

- `search` 后面应写**域名后缀**，这里填的是一串 DNS 服务器 IP。Netty 的 `DnsNameResolver` 会把它们当 search domain 逐个拼接域名查询，全部失败 —— 日志中 `search domain query ... failed as well: [...]` 就是这个列表。
- `nameserver 8.8.8.8`：Google DNS 在国内网络下丢包/超时严重。实测 `host redis-11732...` 解析耗时 **10.4 秒**（能成功但极慢）。
- IPv6 不可用（`ping6 2001:4860:4860::8844` 不通），但 Netty 仍向 IPv6 DNS `2001:4860:4860::8844` 发查询，直接 UDP 发送失败。

**结论**：Redis 服务端正常（TCP 可连、`PING` 返回 `PONG`），问题在客户端解析域名。

### 2.2 次因：超时配置写在了 Spring Boot 不认识的键上

`application-dev.yml` 原配置：

```yaml
spring:
  data:
    redis:
      lettuce:
        timeout: 3000ms   # ❌ 不存在此键
        retry:            # ❌ 不存在此键
          attempts: 3
          enabled: true
```

`spring-boot-data-redis-4.1.0.jar` 的 `spring-configuration-metadata.json` 中，`spring.data.redis` 下合法的超时键只有：

```
spring.data.redis.timeout
spring.data.redis.connect-timeout
spring.data.redis.lettuce.shutdown-timeout
spring.data.redis.lettuce.pool.*
```

非法键被**静默忽略**，实际使用 Lettuce 默认建连超时 **10 秒**，所以日志是 `timed out after 10000 ms` 而不是配置的 3000ms。

### 2.3 附带发现：`lettuce.pool.*` 也没有生效

Lettuce 连接池需要 classpath 上有 `commons-pool2`。`mvn dependency:tree` 确认当前没有引入，因此 `max-active/min-idle/max-wait` 等配置不生效，Lettuce 走共享连接。

## 3. 解决方案

### 3.1 已完成（项目侧）

1. `application-dev.yml` / `application-prod.yml` 改为合法键：

   ```yaml
   spring:
     data:
       redis:
         timeout: 3000ms
         connect-timeout: 3000ms
   ```

2. 删除无效的 `lettuce.timeout` / `lettuce.retry.*`，并在 `lettuce.pool` 上标注需 `commons-pool2` 才生效。
3. 新增 `RedisTimeoutConfigTest`（4 个用例）：
   - dev / prod 的 `timeout`、`connect-timeout` 能被 Binder 绑定为 3s；
   - 不再出现 `lettuce.timeout` / `lettuce.retry` 非法键；
   - `ApplicationContextRunner` 启动 `DataRedisAutoConfiguration`，断言 `LettuceConnectionFactory` 实际拿到 3000ms 命令超时与建连超时。

效果：Redis/DNS 不可达时 3 秒快速失败，而不是卡住请求线程 10 秒。

### 3.2 需要人工处理（系统侧，代码改不了）

1. 修正 DNS：把 `nameserver` 改为国内可用地址（如 `223.5.5.5`、`114.114.114.114`、`202.96.128.86`），并删除 `search` 里的 IP 列表。
2. 或在网络恢复前，用本机 Docker Redis 替代公网实例：

   ```bash
   cd deploy && docker compose -f docker-compose.dev.yml up -d redis
   # 然后 .env 改 REDIS_HOST=127.0.0.1、REDIS_PORT=6387、REDIS_PASSWORD=
   ```

3. 若坚持使用云 Redis，建议换到国内地域或走内网/VPN，避免跨境公网 DNS + TCP 双重不稳定。

## 4. 预防措施

1. **配置键必须可验证**：新增/修改 Spring 配置后，用 `spring-configuration-metadata.json` 核对键名，并像 `RedisTimeoutConfigTest` 一样加断言测试，避免"写了但没生效"。
2. **Redis 故障要降级**：`LoginSessionStore` 已实现读取失败抛 `LoginSessionStoreUnavailableException`，由过滤器回退数据库校验；写失败只记 WARN。
3. **监控连接可用性**：可用 `/api/admin/redis/info`（管理后台）定期探测；生产建议接入指标告警。
4. **日志阈值**：Lettuce 重连日志是 WARN，持续刷屏说明连接长期不可用，应告警而不是忽略。