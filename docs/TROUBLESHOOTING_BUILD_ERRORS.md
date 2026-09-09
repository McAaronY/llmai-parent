# 错误排查记录：llmai-app 编译失败 & 启动失败（PasswordEncoder Bean 缺失）& package 测试失败

> 排查日期：2026-08-26（错误 1/2）、2026-08-26 追加（错误 3）
> 影响模块：`llmai-app`（编译）、应用启动（运行时）、`package` 阶段集成测试
> 结论：错误 1、2 同根同源 —— 本地仓库 `~/.m2` 中的 SNAPSHOT 依赖包过期（陈旧），
> 而构建/运行时只针对 `llmai-app` 单模块操作，导致新旧类混杂；
> 错误 3 是独立问题 —— `@SpringBootTest` 默认 MOCK 环境不支持 WebSocket。
> 状态：✅ 全部已修复（全量重建 BUILD SUCCESS；测试修复后 package 完整通过，52 个测试全部通过）

---

## 一、错误 1：Maven 构建 llmai-app 失败（找不到符号 routeExample）

### 1.1 完整报错

```text
[ERROR] COMPILATION ERROR :
[ERROR] /Users/yangyunli/IdeaProjects/llmai-parent/app/src/main/java/com/yangyun/app/controller/AiRouterController.java:[76,17]
  找不到符号
  符号:   方法 routeExample(java.lang.String)
  位置: 类 com.yangyun.llmai.ai.agent.AgentBuilder
[INFO] 1 error
[INFO] BUILD FAILURE
```

### 1.2 表面上的矛盾

查看源码 `llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/AgentBuilder.java`，第 89 行明明存在该方法：

```java
/** 声明意图识别路由示例，格式：用户问题=>工具名或none */
public AgentBuilder routeExample(String routeExample) {
    this.routeExample = routeExample == null ? "" : routeExample;
    return this;
}
```

源码有方法、编译却报"找不到符号"，说明**编译器看到的不是这份源码**。

### 1.3 根因分析

调用链如下：

1. 在 `app` 目录单独执行 `mvn compile`（或 IDEA 中只 Build `llmai-app` 模块）时，
   `llmai-agent` 不参与本次编译，Maven 转而从**本地仓库**解析依赖：
   `~/.m2/repository/com/yangyun/llmai-agent/1.0-SNAPSHOT/llmai-agent-1.0-SNAPSHOT.jar`
2. 该 jar 是 **8 月 25 日安装的旧版本**。反编译验证（`javap`）显示旧版 `AgentBuilder`
   只有到 `configKey(...)` 为止的方法，**没有 `routeExample(String)`**：

```text
// 旧 jar 中的 AgentBuilder.class（javap 输出节选）
public com.yangyun.llmai.ai.agent.AgentBuilder configKey(java.lang.String);
public com.yangyun.llmai.ai.agent.Agent build();        // <- 到此为止，没有 routeExample
```

3. 而 `AiRouterController.java:76` 调用了 `.routeExample(req.routeExample())`（新代码），
   编译器面对的是"旧字节码 + 新调用方"，于是报错。

一句话总结：**单模块构建绕过了工作区源码，使用了本地仓库里过期的 SNAPSHOT 依赖。**

### 1.4 修复方式

在**父工程根目录** `llmai-parent/` 执行全量构建（推荐）：

```bash
mvn clean install -DskipTests
```

或只构建 app 及其上游依赖：

```bash
mvn clean install -DskipTests -pl app -am
```

- `-pl app`：仅构建 llmai-app 模块；
- `-am`（--also-make）：同时构建它依赖的所有上游模块（llmai-common、llmai-agent 等），
  并把最新 jar 安装进 `~/.m2`。

修复后验证：重新单独编译 `llmai-app`，`BUILD SUCCESS`；新版 jar 中已包含
`public AgentBuilder routeExample(java.lang.String)`。

---

## 二、错误 2：启动失败（SchemaInitializer 需要 PasswordEncoder Bean）

### 2.1 完整报错

```text
***************************
APPLICATION FAILED TO START
***************************

Description:
Parameter 1 of constructor in com.yangyun.llmai.common.db.SchemaInitializer required
a bean of type 'org.springframework.security.crypto.password.PasswordEncoder'
that could not be found.
```

### 2.2 表面上的矛盾

代码本身是完备的，两处证据：

1. `SecurityConfig`（app 模块）已经定义了该 Bean：

```java
@Bean
public PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
}
```

2. 启动类扫描范围已覆盖全部业务模块：

```java
@SpringBootApplication(scanBasePackages = "com.yangyun")  // 包含 com.yangyun.app.security 与 com.yangyun.llmai.common.db
public class AppApplication { ... }
```

3. `llmai-common/pom.xml` 也正确声明了编译期依赖：

```xml
<dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-crypto</artifactId>
</dependency>
```

既然 Bean 定义、组件扫描、依赖三者都正常，为什么运行时还说"找不到"？

### 2.3 根因分析

与错误 1 同源：**开发模式（IDE 运行）时 classpath 上是"新旧混合"的产物。**

本次重构涉及大量文件变动（git status 显示 app/agent/security/tool 等数十个文件增删改）。
在依赖包过期的情况下触发增量编译，会出现典型的连锁反应：

1. `llmai-common` 的旧 jar 先被装进了 `~/.m2`——注意这个旧 jar **已经包含**
   新版 `SchemaInitializer`（构造器第二参数为 `PasswordEncoder`），
   但 `llmai-agent` 的旧 jar 却还没有 `routeExample`，各模块版本参差不齐；
2. IDEA 增量编译时，部分类（如 `SchemaInitializer`）成功编出，
   而 `SecurityConfig.java` 因引用了 `UserMapper / JwtService / AppProperties` 等
   common 模块的新类型、在旧 jar 下无法解析而**编译失败**，
   其 `.class` 文件缺失或停留在旧状态；
3. 启动时组件扫描注册了 `SchemaInitializer`，却**没有可用的 `SecurityConfig`**
   → 容器里根本不存在 `PasswordEncoder` 类型的 Bean 定义；
4. 于是 Spring 在创建 `SchemaInitializer` 时抛出
   `required a bean ... that could not be found`。

即：报错指向的"缺 Bean"只是**症状**，真正的病灶依旧是**构建产物不一致**。
只要让所有模块基于同一份最新源码重新编译，`SecurityConfig` 正常参与扫描后，
`passwordEncoder()` Bean 自然会被注册，错误随之消失。

### 2.4 修复方式

与错误 1 相同，全量重建即可：

```bash
# 项目根目录
mvn clean install -DskipTests
```

然后在 IDEA 中执行：

1. Maven 面板 → **Reload All Maven Projects**（刷新依赖）；
2. **Build → Rebuild Project**（丢弃全部增量产物，强制全量重编）;
3. 重新以 dev 模式启动 `AppApplication`。

---

## 三、错误 3：IDEA 执行 mvn package 失败（WebSocket 容器初始化失败）

> 2026-08-26 追加

### 3.1 现象

在 IDEA 中执行 Maven `package`（不带 `-DskipTests`，会跑测试）时，前 8 个模块全部通过，
`llmai-app` 的测试阶段报错：

```text
[ERROR] Tests run: 2, Failures: 0, Errors: 2  -- in com.yangyun.app.AppApplicationTests
[ERROR] Failed to execute goal ... maven-surefire-plugin:3.5.4:test on project llmai-app
Caused by: org.springframework.beans.factory.BeanCreationException:
    Error creating bean with name 'createWebSocketContainer'
    defined in class path resource [com/yangyun/app/config/WebSocketConfig.class]:
    Attribute 'jakarta.websocket.server.ServerContainer' not found in ServletContext
```

### 3.2 根因分析

**不是数据库问题**（排查时 MySQL 3307 / Redis 6387 均正常监听），而是测试环境不支持 WebSocket：

1. `AppApplicationTests` 使用 `@SpringBootTest` 默认的 `WebEnvironment.MOCK`，
   它基于 `MockServletContext`——一个模拟的 Servlet 环境；
2. 主工程的 `WebSocketConfig#CreateWebSocketContainer()` 定义了
   `ServletServerContainerFactoryBean` Bean，其 `afterPropertiesSet()` 会强制断言
   `ServletContext` 中存在 `jakarta.websocket.server.ServerContainer` 属性；
3. Mock 环境没有这个属性 → 断言失败 → 整个 ApplicationContext 加载失败
   → 该测试类所有用例全部报错。

即：真实启动（java -jar）没问题，只有 **MOCK 环境下的集成测试**会踩中。

### 3.3 修复方式

修改 `app/src/test/java/com/yangyun/app/AppApplicationTests.java`，
让集成测试启动真实的内嵌 Tomcat（自带 WebSocket 支持）：

```java
// 修改前
@SpringBootTest

// 修改后
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppApplicationTests { ... }
```

修复后重跑同一条命令：`Started AppApplicationTests in 4.847 seconds`，
全部 52 个测试通过，`BUILD SUCCESS`。

### 3.4 备注

- 测试日志中的 `ERROR login query error`、`意图识别失败，降级到默认对话 Agent`、
  `工具执行异常: notExists` 等，都是**异常路径用例故意打印的错误日志**，
  对应测试实际全部通过（Failures: 0），属正常现象；
- 若 CI/无外部数据库环境需要跳过集成测试，可执行 `mvn package -DskipTests`，
  或给测试类加 `@Tag("integration")` 后用 Surefire 过滤，避免一刀切。

---

## 四、经验总结与预防措施

| # | 措施 | 说明 |
|---|------|------|
| 1 | 多模块聚合工程**始终从根目录构建** | 单模块 `mvn compile` 会用 `~/.m2` 里的旧 SNAPSHOT，极易造成新旧混杂 |
| 2 | 必须单模块构建时加 `-am` | `mvn install -pl app -am` 会连带重建并安装全部上游依赖 |
| 3 | 改动跨模块接口后立即 `install` | 给其他模块新增方法（如本例的 `routeExample`）后，先在根目录 `mvn install`，再回到 IDE 开发 |
| 4 | IDEA 定期 Reload + Rebuild | Maven 面板 Reload All Maven Projects；怀疑产物脏时直接 Rebuild Project |
| 5 | 终极清理手段 | 删除 `~/.m2/repository/com/yangyun` 整个目录后全量重建，彻底排除本地缓存干扰 |
| 6 | 报错翻译技巧 | "找不到符号"但源码里明明有 → 九成是编译器读到了旧字节码；"Bean 找不到"但配置里明明有 → 检查对应 `@Configuration` 类是否真的被编译/扫描加载 |
| 7 | 含 WebSocket 的应用做 `@SpringBootTest` 集成测试 | 必须指定 `webEnvironment = RANDOM_PORT`（真实 Servlet 容器），默认 MOCK 环境没有 Jakarta WebSocket 支撑，会导致 `ServletServerContainerFactoryBean` 初始化失败 |

### 附：本次修复执行记录

```bash
# 1. 复现错误（单模块构建）
cd app && mvn clean compile
# -> 找不到符号 routeExample(java.lang.String)，BUILD FAILURE ✅复现

# 2. 全量重建（根目录）
cd .. && mvn clean install -DskipTests
# -> 9 个模块全部编译安装，BUILD SUCCESS ✅

# 3. 验证：再次单模块构建
cd app && mvn clean compile
# -> BUILD SUCCESS ✅

# 4. 验证：新 jar 已包含 routeExample 方法
unzip -p ~/.m2/repository/com/yangyun/llmai-agent/1.0-SNAPSHOT/llmai-agent-1.0-SNAPSHOT.jar \
  com/yangyun/llmai/ai/agent/AgentBuilder.class > /dev/null && \
  javap -classpath ... AgentBuilder | grep routeExample
# -> public com.yangyun.llmai.ai.agent.AgentBuilder routeExample(java.lang.String); ✅
```
