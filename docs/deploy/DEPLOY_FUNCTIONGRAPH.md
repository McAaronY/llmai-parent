# llmai-app FunctionGraph 部署指南（华为云 华南-广州）

> 更新日期：2026-11-18
> 适用版本：Spring Boot 4.1 / Java 21 多模块工程
> 部署形态：容器镜像（FunctionGraph HTTP 函数）+ 镜像内打包 `.env`
> 线上镜像：`swr.cn-south-4.myhuaweicloud.com/aaron/llmai-app:20261118-1131`
> 已验证：函数公网调用 `/actuator/health` → 200 UP，内存 332MB/1024MB

---

## 一、文件清单

| 文件 | 作用 |
|---|---|
| `deploy-gf/Dockerfile.fg` | FunctionGraph 专用多阶段构建（与 `deploy/Dockerfile` 本地版分离） |
| `deploy-gf/build-push.sh` | 校验 + 构建 + 打标签 + 推送 SWR 一体化脚本 |
| `.dockerignore` | 构建上下文过滤（169MB → 4.2MB），**故意不排除 `.env`** |
| `.env` | prod 全部配置（随镜像打包，见下） |

### 与 `deploy/Dockerfile`（本地版）的关键差异

| 项 | 本地版 | FunctionGraph 版 | 原因 |
|---|---|---|---|
| 端口 | 8081 | **8000** | 平台 HTTP 函数只认 8000 |
| USER | `llmai` 非 root | 不写 | 平台以 UID 1003 启动 |
| HEALTHCHECK | 有 | 无 | 平台不读 |
| 堆参数 | MaxRAMPercentage | 写死 `-Xmx448m` | cgroup 未暴露时按宿主机算堆 |
| 日志 | 双写文件 | 仅 stdout（镜像内 `logback-fg.xml`） | `/opt` 只读，日志只能走 stdout |
| 配置 | 运行时挂载 `.env` | **`COPY .env` 进镜像** | 函数不支持挂载卷 |
| 可写盘 | 工作目录可写 | 全部指向 `/tmp` | 平台只有 `/tmp` 可写 |

---

## 二、配置：`.env` 必须随镜像打包

FunctionGraph 容器镜像函数**不支持挂载卷**，而 `application-prod.yml` 里 39 个无默认值的
`${VAR}` 缺一个就启动失败（`Could not resolve placeholder`）。因此：

1. `Dockerfile.fg` 中 `COPY .env ./.env`（权限必须 644：平台 UID 1003 要能读）
2. 启动参数 `-Dspring.config.import=optional:file:/opt/llmai/.env[.properties]` 用**绝对路径**读取
   （平台启动容器时的工作目录不是 WORKDIR，相对路径不可靠；也不能把 `.env` 放 `/tmp`，
   平台可能把 `/tmp` 挂成 tmpfs 覆盖掉）
3. `build-push.sh` 构建前自动校验：从 `application-prod.yml` 提取全部无默认值占位符与 `.env`
   键名比对，缺失则列出并退出（`SKIP_ENV_CHECK=1` 可跳过）

> ⚠️ 代价：`.env` 明文留在镜像层，有镜像拉取权限的人 `docker save` 即可读出密钥。
> 收紧方案：改用函数环境变量注入，不打包 `.env`。

2026-11-18 补齐的 14 个 prod 必填键（之前缺失导致校验失败）：

```text
WEBHOOK_URL                      # 取 webhookURL 的值（占位符不做 relaxed 匹配）
ROUTER_LLM_BASE_URL/API_KEY/MODEL  # 复用 CHAT_LLM_*
LLM_SKILLS_ENABLED=true / LLM_SKILLS_EXPOSE_MODE=CATALOG / LLM_SKILLS_ROOT=/tmp/skills
LLM_SEMANTIC_MEMORY_ENABLED=true / _ASYNC=true / _KEY=（留空）
LLM_TOOL_CACHE_ENABLED=true / LLM_TOOL_CACHE_TTL=300
LLM_MEMORY_TTL_SECONDS=604800 / LLM_LOG_MAX_PAYLOAD_CHARS=2000
```

---

## 三、构建与推送

### 3.1 前置条件

- Docker Desktop 已启动（`docker info` 成功）
- 已 `docker login` 华为云 SWR（控制台右上角「登录指令」复制命令执行）
- SWR 已存在组织 `aaron`（华南-广州）

### 3.2 命令（deploy-gf 目录或项目根都行，脚本自动定位项目根）

```bash
cd deploy-gf

# 标准：默认 tag 为当天日期时间，推送到 aaron 组织
ORG=aaron ./build-push.sh

# 指定 tag / 强制重建（镜像已存在时脚本默认跳过 build 直接 push）
ORG=aaron TAG=20261118-1131 ./build-push.sh
ORG=aaron FORCE=1 TAG=20261118-1131 ./build-push.sh
```

脚本内置校验（按序拦截）：项目根定位 → docker 命令/daemon → `.dockerignore` 存在性 →
`.env` 存在性 → prod 占位符完整性 → build → tag → push。

### 3.3 基础镜像换源（国内网络）

国内直连 docker.io 慢，基础镜像可参数化切源（默认官方地址，行为不变）：

```bash
MAVEN_IMAGE=docker.xuanyuan.run/library/maven:3.9-eclipse-temurin-21 \
JRE_IMAGE=docker.xuanyuan.run/library/eclipse-temurin:21-jre-alpine \
ORG=aaron ./build-push.sh
```

> 注意：`docker.xuanyuan.run` 需先 `docker login`；公共免费加速器（`.me` 后缀）实测会
> 403/限流，对 158MB 大镜像基本不可用。

构建提速已内置：`.dockerignore` 把上下文压到 4.2MB；`RUN --mount=type=cache,target=/root/.m2`
让 Maven 依赖只下一次（后续构建约 80 秒）。

---

## 四、函数配置（FunctionGraph 控制台）

| 字段 | 值 | 说明 |
|---|---|---|
| 创建方式 | 容器镜像 | |
| 函数类型 | **HTTP 函数** | |
| 区域 | 华南-广州（cn-south-4） | 必须与镜像同区域 |
| 容器镜像 URL | `swr.cn-south-4.myhuaweicloud.com/aaron/llmai-app:20261118-1131` | 换镜像只改 tag |
| **内存** | **1024 MB** | **128MB 起不来**（`RuntimeMemoryExceedLimit`）；512MB 很紧张 |
| 超时 | 建议 **90s** | 冷启动实测 43~45s，60s 很临界 |
| 访问公网 | 开启 | 要连远程 MySQL / Redis / LLM API |

镜像为私有，需给函数配置 SWR 拉取委托（授权 `aaron` 组织）。

### 域名

- **默认公网 URL**：函数开启公网访问后自动生成（`https://<函数名>-xxxx.cn-south-4.myhuaweicloud.com`），
  在「基本信息 / 公网访问」一栏查看，开箱即用。
- **自定义域名**：控制台「自定义域名」入口添加 + 域名服务商处 CNAME 指向，必须配 TLS 证书。
- **业务 Origin 白名单**：REST 无 CORS 限制；WebSocket（`/public/ws`）有 Origin 校验
  （`WebSocketConfig.isAllowedOrigin`），生产前端域名必须与 `.env` 的 `ALLOWED_WS_ORIGIN`
  一致，改后需重建镜像。

### 测试事件模板

先打健康检查确认函数通了，再测业务：

```json
{
  "path": "/actuator/health",
  "httpMethod": "GET",
  "headers": {},
  "queryStringParameters": {},
  "body": "",
  "isBase64Encoded": false
}
```

```json
{
  "path": "/api/auth/login",
  "httpMethod": "POST",
  "headers": { "Content-Type": "application/json" },
  "queryStringParameters": {},
  "body": "{\"username\":\"用户名\",\"password\":\"密码\"}",
  "isBase64Encoded": false
}
```

要点：`path` 带前导斜杠；`body` 是**字符串**（内部 JSON 要转义引号）；`httpMethod` 大写。

---

## 五、踩坑记录（2026-11-18 实测全记录）

按暴露顺序排列，每条都是**线上必然复现**的问题：

| # | 现象 | 根因 | 修复 |
|---|---|---|---|
| 1 | 脚本报「请在项目根执行」 | 脚本按**调用时当前目录**找 `pom.xml` | 脚本开头 `BASH_SOURCE` 定位自身目录并 `cd` 到上级 |
| 2 | Maven 构建失败（找不到父 pom） | `COPY pom.xml ../` 把父 pom 落到 `/`，子模块 `../pom.xml` 解析不到 | `COPY pom.xml ./` |
| 3 | `-pl app -am` 失败 | 漏拷 `llmai-rbac/pom.xml`（根 pom modules 有 12 个） | 补齐全部 12 个模块 pom |
| 4 | 构建卡死在下载 | 无 `.dockerignore`（上下文 169MB）+ 国内拉 docker.io 慢 | `.dockerignore`（→4.2MB）+ 基础镜像参数化 + `.m2` cache mount |
| 5 | `Unrecognized option: --spring.profiles.active=prod` JVM 拒绝启动 | `--spring.*` 是 Spring 参数，放 `-jar` **之前**被 JVM 当 JVM 选项 | 移到 `-jar xxx.jar` 之后 |
| 6 | `Could not resolve placeholder`（推上去 100% 起不来） | `.env` 没打包 / 或平台改了工作目录导致相对路径失效 | `COPY .env` + `-Dspring.config.import` 绝对路径 |
| 7 | `OOMKilled` | 函数内存实际只有 128MB，`-Xms192m` 一启动就超 | 控制台改 1024MB；JVM 参数按 ≤800MB 预算重排 |
| 8 | `AccessDeniedException: /opt/llmai` `无法创建收件箱目录: /opt/llmai/.team/inbox` | 平台 UID 1003 运行且 `/opt` 只读，业务按工作目录建目录（`FileMessageBus` 等） | `-Duser.dir=/tmp`，所有相对写入落可写区 |
| 9 | push 报 `Authenticate Error - Get user token error` | SWR 登录态过期 | 重新 `docker login`（控制台「登录指令」） |
| 10 | push 报 `Failed to find namespace in llmai` | SWR 组织不存在（脚本默认 `ORG=llmai`） | 用实际组织：`ORG=aaron` |

### 第 7、8 条的内存预算（1024MB 函数规格）

| 参数 | 值 |
|---|---|
| 堆 | `-Xms192m -Xmx448m` |
| Metaspace | `-XX:MetaspaceSize=96m -XX:MaxMetaspaceSize=160m` |
| CodeCache | `-XX:ReservedCodeCacheSize=48m` |
| Direct | `-XX:MaxDirectMemorySize=64m` |
| 线程栈 | `-Xss512k` |
| 合计 + 余量 | ≈800MB，实测稳态 332MB |

### 本地等价验证方法（重要教训）

**本地容器默认 root，`/opt` 可写，会掩盖线上只读问题。** 验证必须加平台等价条件：

```bash
docker run --user 1003:1003 --read-only --tmpfs /tmp:rw,exec \
  -m 1024m --memory-swap 1024m -w /tmp -p 8000:8000 <镜像>
```

2026-11-18 用该条件验证通过：启动 44.8s，`/actuator/health` 200，消息总线落
`/tmp/.team/inbox`，`.env` 加载 51 个变量，内存 337MiB。

---

## 六、当前镜像的已知偏差（待重建）

线上 `20261118-1131` 的层内容与 `20261118-0217` 相同，ENTRYPOINT 是
`docker commit --change` 修补得到的（用于快速迭代，功能已线上验证）。
`Dockerfile.fg` 已是最终正确版本，待以下任一条件满足后执行真正重建：

- 删除 Docker Desktop 中失效的 registry mirror（`docker.xuanyuan.me` 现返回 403），或
- 配置一个可用的镜像源

重建命令（Maven 依赖已在 BuildKit cache，约 80 秒）：

```bash
cd deploy-gf && ORG=aaron FORCE=1 TAG=$(date +%Y%m%d-%H%M) ./build-push.sh
```

---

## 七、FAQ

**Q: 改了 `.env` 里某个值，要重新构建吗？**
要。`.env` 是 `COPY` 进镜像的，任何变更都需重 build + push（层缓存命中时约 90 秒）。

**Q: 改了 Java 代码呢？**
重 build + push，然后函数会拉新 tag（换 tag 名最稳，平台对同 tag 有拉取缓存）。

**Q: 冷启动 45 秒，请求会超时吗？**
首次调用会等容器就绪，90s 超时内能完成；之后的调用是热实例（500ms 级）。
若业务要求首调也快，可配置预留实例。

**Q: 日志在哪看？**
函数只输出 stdout（`logback-fg.xml` 覆盖 jar 内双写配置），在 FunctionGraph 控制台
「日志」页查看。

**Q: 为什么日志里还有一条 `⚠️ 未找到 .env 文件`？**
`AppApplication.loadEnvFile()` 自带加载器只查 `./` 和 `../`，容器里必然打这条 warning，
属无害噪音；实际配置由 `-Dspring.config.import` 绝对路径提供（`✅ 已加载 .env` 不会打印，
但 `.env` 里的值生效可通过日志佐证，如 `llm.skills.roots ... /tmp/skills`）。
彻底消除需要改 `AppApplication` 支持 `SPRING_CONFIG_IMPORT` 时跳过，未做（避免夹带改动）。

**Q: 计费口径？**
按「执行时长 × 实际内存」计费，实测 `billing duration: 510ms, billing memory: 1024MB`
（热实例）。冷启动的 initialize 阶段也计费。
