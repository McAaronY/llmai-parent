# llmai-app 打包部署指南

> 更新日期：2026-08-26
> 适用版本：Spring Boot 4.x / Java 21 多模块工程
> 部署形态：单个可执行 fat jar + 同目录 `.env` 配置 + 外部 MySQL / Redis（对应迁移规格 §3）

---

## 一、打包

### 1.1 前置条件

| 项 | 要求 |
|---|---|
| JDK | 21+（编译与运行均要求） |
| Maven | 3.9.x（项目自带 wrapper：`app/mvnw`，或 IDEA 内置 Maven） |
| 数据库 | 不需要本地安装，prod 由外部 MySQL / Redis 提供 |

### 1.2 打包命令

**在父工程根目录执行（重要，不要只构建 app 模块）**：

```bash
cd llmai-parent

# 标准打包：编译全部模块 + 跳过测试
mvn clean package -DskipTests -pl app -am

# 或完整打包含测试（需本地可连 MySQL:3307 / Redis:6387）
mvn clean package -pl app -am
```

产物位置：

```text
app/target/llmai-app-1.0-SNAPSHOT.jar   # 约 68MB 的可执行 fat jar
```

> ⚠️ 已修复的坑：本项目 parent 是自定义的 `llmai-parent`（未继承 spring-boot-starter-parent），
> `spring-boot-maven-plugin` 必须显式绑定 `repackage` 目标才会打 fat jar，
> 否则产出只有 81KB 的普通 jar，无法 `java -jar` 启动。
>
> 验证方法：`unzip -p xxx.jar META-INF/MANIFEST.MF` 应包含
> `Main-Class: org.springframework.boot.loader.launch.JarLauncher`
> 和 `Start-Class: com.yangyun.app.AppApplication`。

---

## 二、部署（裸机 / systemd 方式）

### 2.1 服务器环境准备

```bash
# 安装 Java 21（以 Debian/Ubuntu 为例）
sudo apt install openjdk-21-jre-headless
java -version   # 确认 21+

# 准备目录
sudo mkdir -p /opt/llmai && cd /opt/llmai
```

### 2.2 上传产物与配置

```bash
# 上传 jar 并改个不带 SNAPSHOT 的名字
scp app/target/llmai-app-1.0-SNAPSHOT.jar user@server:/opt/llmai/llmai-app.jar
```

创建 `.env`（参考项目根目录 `.env.example`，放在 **jar 同目录** `/opt/llmai/.env`）：

```properties
SPRING_PROFILES_ACTIVE=prod
PORT=8081

# ===== 必填项（缺失启动直接失败 fail-fast）=====
JWT_SECRET=随机字符串至少32位
KEY=your-aes-key
webhookURL=https://your-domain.com/serverApi/api/public/hook/
REPO_NAME=my-cognition
GITHUB_OWNER=your-github-user
GITHUB_TOKEN=ghp_xxx

# ===== MySQL（外部独立部署）=====
MYSQL_HOST=127.0.0.1
MYSQL_PORT=3306
MYSQL_DB=llmai_serverhub
MYSQL_USER=root
MYSQL_PASSWORD=xxx

# ===== Redis =====
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_PASSWORD=

# ===== LLM 密钥（prod 必填）=====
LLM_API_KEY=
ROUTER_LLM_API_KEY=
CHAT_LLM_API_KEY=

# ===== WebSocket Origin 白名单（可选追加）=====
ALLOWED_WS_ORIGIN=
```

> 权限建议：`chmod 600 /opt/llmai/.env`（内有密钥，仅运行用户可读）。

### 2.3 配置 systemd 开机自启

使用仓库内的模板 `deploy/llmai-app.service`：

```bash
sudo cp deploy/llmai-app.service /etc/systemd/system/
# 按服务器实际 JDK 路径修改 ExecStart 中的 java 绝对路径
sudo systemctl daemon-reload
sudo systemctl enable --now llmai-app
```

常用运维命令：

```bash
systemctl status llmai-app          # 查看状态
journalctl -u llmai-app -f          # 跟踪日志
sudo systemctl restart llmai-app    # 重启
sudo systemctl stop llmai-app       # 停止（触发优雅停机，最长等 5s 排空请求）
```

### 2.4 手动方式启动（不用 systemd 时）

```bash
cd /opt/llmai
SPRING_PROFILES_ACTIVE=prod nohup java -Xms256m -Xmx512m -jar llmai-app.jar > app.out 2>&1 &
```

---

## 三、部署（Docker 方式，可选）

```dockerfile
# Dockerfile（放在项目根目录）
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY app/target/llmai-app-*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-Xms256m", "-Xmx512m", "-jar", "app.jar"]
```

```bash
mvn clean package -DskipTests -pl app -am
docker build -t llmai-app:latest .
# .env 通过 env-file 注入；MySQL/Redis 用宿主机地址或 compose 网络
docker run -d --name llmai \
  -p 8081:8081 \
  -e SPRING_PROFILES_ACTIVE=prod \
  --env-file .env \
  -v /opt/llmai/logs:/app/logs \
  llmai-app:latest
```

---

## 四、验证与回滚

### 4.1 启动验证

```bash
curl http://localhost:8081/actuator/health     # 期望 {"code":...} 或 HTTP 200
tail -f logs/app.log                            # 日志按天切割保留 7 天
```

启动成功的标志日志：

```text
INFO c.y.l.common.db.SchemaInitializer - 数据库 Schema 初始化完成   # 幂等建表 + 种子管理员 xiaoyang/admin
INFO o.s.boot.tomcat.TomcatWebServer - Tomcat started on port 8081
INFO com.yangyun.app.AppApplication - Started AppApplication in X seconds
```

接口抽查：

```bash
# 免鉴权端点
curl http://localhost:8081/api/auth/health 2>/dev/null || curl -I http://localhost:8081/swagger-ui.html
# 受保护端点应返回 401 JSON
curl http://localhost:8081/api/xxx   # → {"code":401,...}
```

### 4.2 回滚

```bash
cd /opt/llmai
cp llmai-app.jar llmai-app.jar.bak.$(date +%Y%m%d)      # 升级前备份
# 出问题回滚：
sudo systemctl stop llmai-app
cp llmai-app.jar.bak.20260826 llmai-app.jar
sudo systemctl start llmai-app
```

数据库无需回滚脚本——SchemaInitializer 启动时幂等建表/补列，旧版代码可直接跑在新库上。

---

## 五、常见部署问题排查

| 现象 | 原因与处理 |
|---|---|
| 启动即退出，日志提示某配置缺失 | prod profile 所有必填项 fail-fast，对照 `.env.example` 补齐 `.env` |
| `JWT_SECRET` 相关校验失败 | 密钥长度必须 ≥ 32 字符 |
| 连不上 MySQL / Redis | 检查 `.env` 中 HOST/PORT/密码；确认外部库已建库 `llmai_serverhub`（dev 的 `createDatabaseIfNotExist` 仅 dev 生效） |
| 访问 403/401 异常 | 检查请求是否带 `Authorization: Bearer <token>`；`/api/public/**`、`/api/auth/**` 免鉴权 |
| WebSocket 连不上 | 前端 Origin 必须在白名单（localhost:3000 / localhost:8081 / `ALLOWED_WS_ORIGIN`），且握手 URL 带 `clientId=` 参数 |
| 端口占用 | 改 `.env` 中 `PORT` 或释放端口 |

---

## 六、本次已修复的打包相关缺陷

1. **fat jar 打不出来**（2026-08-26）：`app/pom.xml` 的 `spring-boot-maven-plugin` 显式绑定 `repackage`；
   此前只能打出 81KB 的不可执行 jar。
2. 冒烟测试已验证：jar 可独立启动（Schema 初始化 → Tomcat 监听 → health 200 → SIGTERM 优雅停机）。
