# 通用 Agent 开发规范

> 适用于所有软件项目的通用开发规范  
> 强制执行，违反规则的 PR 会被退回。

---

## 一、开发流程（强制顺序）

```
需求 → 整理功能 & 拆分需求 → 形成开发功能点文档 → 编写代码 → 验证测试 → 形成交付文档
```

每一环节不可跳过，交付前必须完成后一环节。

---

## 二、代码质量与架构原则

1. **系统始终可运行**：每次修改代码后系统必须能正常运行，功能实现需匹配开发环境与依赖。
2. **代码通俗易懂**：不使用特殊技巧，不炫技。
3. **遵循项目架构**：按既有架构开发，不随意引入新模式。
4. **数据表和实体一致**：必须保证数据库的必填字段在开发过程中与写入数据库的代码一一对应，不能出现 `Field 'planner_id' doesn't have a default value` 这类错误。
5. **关键日志 + 测试用例**：功能开发必须带关键日志和测试用例，且**测试用例必须全部通过**。
6. **接口文档与前端交付**：
   - 接口在 **swagger-ui**（或项目约定的 API 文档工具）中合理分组；
   - 每个接口生成前端开发需求文档，放到 `docs/frontend` 目录。
7. **验证与收尾**：
   - 测试完**关闭端口**；
   - 确保每个接口都返回 **200 正常状态**后，才能告知用户功能完成。
8. **测试必须在 Docker 镜像中进行**：
   - 所有集成测试、启动测试、接口测试均须在本地构建的 Docker 镜像中执行；
   - 禁止直接在宿主机用 `mvn spring-boot:run` 或 IDE 直接启动进行验证；
   - 每次代码变更后，必须先 `mvn package -DskipTests` 构建 JAR，再 `docker build` 打包镜像，最后在容器中验证。
9. **保持代码库干净**：
   - 禁止备份/临时文件（`*.bak`、`*.tmp`、`~`、`.swp`）；
   - 禁止提交编译产物（`.class`/`jar`/`dist`/`build`）、OS 文件（`.DS_Store`）、调试日志、一次性脚本；
   - 确需本地产物时先加入 `.gitignore`；
   - 开发中产生的无用文件**即时清理**，任务完成前确认工作区无多余文件。
10. **代码必须是生产级**：编写的代码必须是可直接上生产的实现，禁止 demo 性代码。
    - 禁止硬编码“示例流程/示例数据/示例配置”类占位内容（如 `demoProcess`、`示例审批`）；
    - 禁止只跑通不闭环的简化实现（如只有 `开始 → 单个审批 → 结束` 的演示流程）；
    - 每个功能必须有完整业务语义：入参校验、状态流转、异常分支、权限、日志、落库。
11. **代码范围必须匹配模块特性**：按模块自身职责写代码，不写与本模块无关的功能代码，也不写“测试性代码”。
    - 不属于该模块的职责不添加（如工作流模块不写业务单据 CRUD）；
    - 禁止在业务代码中留下仅为临时验证服务的测试钩子、调试开关、“试跑用”的接口或分支；
    - 验证行为放在测试用例或容器实测中完成，不能污染生产代码。
12. **功能不完整或模块边界不清晰时禁止乱开发**：
    - 先核实功能范围、接口契约、业务流程、依赖关系，确认清楚再动手；
    - 需求含糊、能力边界未定、上下游未对齐时，**先向用户确认**，不得自行假设后开工；
    - 禁止“先写再说、边写边猜”的实现方式；不确定的 API 必须先查类型声明或官方文档。
---

## 三、禁止事项

1. ❌ 不能在系统中安装软件；如确需安装，**必须先询问用户**是否允许。
2. ❌ 不能读取开发目录以外的目录，以及和项目无关的信息。
3. ❌ 不能上传用户的敏感数据，特别是发布环境的环境变量参数。
4. ❌ 不能在代码中出现硬编码的sql
5. ❌ 不能写出有漏洞的代码
6. ❌ 不能写 demo 性代码：硬编码示例流程/示例数据、只跑通不闭环的演示实现，一律不算交付。
7. ❌ 不能写与模块职责无关的功能代码，也不能把测试性代码（调试钩子、临时开关、试跑接口）留在生产代码里。
8. ❌ 功能不完整、模块边界不清晰时不能开工，必须先核实功能、接口、流程并与用户确认。
9. ❌ 不能把多条命令用 `&&` / `;` 串成一个长命令一次执行（尤其是「构建 + 打镜像 + 重启容器 + `sleep` 等待 + 查日志」这类组合）。
   终端会长时间无输出被判为卡死，中途失败也无法定位是第几步。
   **必须拆分为一步一条命令**，每步确认输出后再进入下一步；耗时步骤（`mvn`、`docker build`）单独执行并单独设置超时。

---

## 四、接口响应统一规范（强制）

### 4.1 响应体三段式

所有 **HTTP REST 接口**响应体必须为：

```json
{
  "code": 200,
  "message": "ok",
  "data": {}
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `code` | int | ✅ | 业务状态码：`200`=成功；`4xx`=业务错误；`5xx`=系统错误 |
| `message` | string | ✅ | 人类可读提示，成功通常为 `"ok"` |
| `data` | object | ✖ | 业务载荷；失败时统一为 `null`（**保留 key，值为 null**，不省略字段） |

**HTTP 状态码约定**：除 `401/403/404/500` 等网关级错误由框架直接返回外，业务错误的 **HTTP 状态恒为 200**，真正的错误码由 `code` 字段表达。

### 4.2 后端实现（必须）

只允许通过项目统一的响应工厂类（如 `Resp`）构造响应，**禁止**在 Controller/Service 里手工拼装 `code`/`message`。

```java
// ✅ 推荐
return Resp.ok(data);                 // 成功 + data
return Resp.okMsg("保存成功");        // 成功 + 仅 message
return Resp.err(400, "参数不合法");   // 业务错误

// ❌ 禁止
return Map.of("code", 200, "data", data);
```

### 4.3 Controller 写法

```java
// ✅ Controller 直接返回强类型 Result<T>，泛型尽量具体
@GetMapping("/users/{id}")
public Result<UserDto> getUser(@PathVariable Long id) {
    return userService.findById(id);
}
```

- **不要**二次包装：Service 返回的 `Result<T>` 直接 return。
- **不要**用 `Result<Object>` / `Map<String, Object>` 当返回类型，避免失去类型保护。

### 4.4 Service 层（建议）

业务 Service 方法同样返回 `Result<T>`：

1. Controller 不必关心 code/message 拼装；
2. Service 异常 → 抛 `BusinessException(code, msg)`，由全局异常处理器统一转 `Result.err(...)`；
3. 单元测试可直接断言 `result.getCode()` / `result.getData()`。

```java
public Result<UserDto> findById(Long id) {
    UserEntity e = userMapper.selectById(id);
    if (e == null) throw new BusinessException(404, "用户不存在");
    return Resp.ok(UserDto.from(e));
}
```

### 4.5 异常处理（自动）

- 业务异常 → 抛 `BusinessException(code, msg)`，全局异常处理器捕获转 `Result.err(...)`；
- 校验失败 → `@Valid` 抛 `MethodArgumentNotValidException` → 自动 `400 + 校验消息`；
- 兜底异常 → 任意 `Exception` → `500 + "服务器内部错误"`（已记 ERROR 日志）。

**不要**在 Controller 里 `try/catch` 后 `return Resp.err(...)`——抛异常更干净。

### 4.6 不适用本规范的范围

| 场景 | 原因 |
|------|------|
| WebSocket 消息 | 协议本身是消息类型三段式结构 |
| 第三方 Webhook | 按第三方约定的固定结构返回 |
| 文件下载 / SSE / 二进制流 | 由 `produces` 决定，不能套 JSON 包装 |
| 框架自身接口（SpringDoc / Actuator 等） | 由框架管理 |

### 4.7 前端解析路径（必须稳定）

前端统一从 `code` 判业务结果，从 `data` 取业务字段：

```js
const res = await fetch('/api/foo');
const body = await res.json();      // { code, message, data }
if (body.code === 200) {
    use(body.data);
} else {
    toast.error(body.message);
}
```

**禁止前端依赖顶层自定义字段**（如 `output` / `result`），所有业务字段必须在 `data` 下。

### 4.8 历史风格迁移

旧的手工 Map 拼装 API 仅保留为 `@Deprecated`，供老代码平滑迁移；**新代码一律使用统一工厂方法**。

---

## 五、数据库开发规范（强制）

### 5.1 设计原则

1. **表名 / 字段名统一风格**：小写 + 下划线（`snake_case`），表名用复数，字段名见名知意，禁止拼音缩写。
2. **每张表必须有主键**：优先自增 `BIGINT` 或雪花 ID，禁止无主键表。
3. **必备审计字段**：至少包含 `created_at`、`updated_at`；逻辑删除用 `deleted`（0/1）或 `deleted_at`，二选一并全库统一。
4. **字段可空性明确**：能 `NOT NULL` 的字段一律 `NOT NULL` 并给默认值，避免三态（NULL/空/值）混乱。
5. **实体与表结构一一对应**：数据库必填字段（`NOT NULL` 且无默认值）必须在实体/DTO 与写入逻辑中全部赋值，禁止依赖数据库兜底默认值。
6. **金额、时间等敏感类型**：金额用 `DECIMAL`，禁止 `FLOAT/DOUBLE`；时间统一 `DATETIME` 或 `TIMESTAMP`，全库时区一致。
7. **字符集与排序规则**：统一 `utf8mb4`，排序规则全库一致。

### 5.2 命名与约束

| 对象 | 命名规则 | 示例 |
|------|----------|------|
| 表 | `业务前缀_复数名词` | `sys_user`、`biz_order` |
| 主键 | `id` | `id` |
| 外键字段 | `关联表名单数_id` | `user_id` |
| 普通索引 | `idx_表名_字段` | `idx_user_phone` |
| 唯一索引 | `uk_表名_字段` | `uk_user_email` |
| 外键约束 | `fk_表名_关联表` | `fk_order_user` |

- 索引、约束必须显式命名，禁止依赖数据库自动生成的名字。
- 禁止使用数据库保留字作为表名/字段名（如 `order`、`key`、`desc`）。

### 5.3 索引规范

1. 高频查询条件、`JOIN` 关联字段、`ORDER BY` 字段必须建索引。
2. 联合索引遵循**最左前缀**原则，字段顺序按区分度从高到低。
3. 单表索引数量控制在合理范围（一般 ≤ 5 个），写多读少的表慎加索引。
4. 禁止在索引列上做函数运算或隐式类型转换，否则索引失效。
5. 大字段（`TEXT`/`BLOB`）不建普通索引，必要时用前缀索引。

### 5.4 SQL 编写规范

1. **禁止 `SELECT *`**，只查需要的列。
2. **禁止拼接 SQL**，必须使用参数化查询 / ORM 预编译，防 SQL 注入。
3. 批量操作必须分批（如每批 500~1000 条），禁止一次性大事务。
4. 更新/删除必须带 `WHERE` 条件；生产环境禁止无 `WHERE` 的 `UPDATE`/`DELETE`。
5. 分页查询深分页（`LIMIT offset, n` 且 offset 很大）改用游标/主键范围查询。
6. 复杂 SQL 必须 `EXPLAIN` 验证执行计划，禁止全表扫描出现在高频接口中。

### 5.5 事务规范

1. 事务边界放在 **Service 层**，Controller 不开启事务。
2. 事务内**禁止远程调用、HTTP 请求、发消息等耗时操作**，避免长事务锁表。
3. 事务方法保持短小，只包裹必要的写操作。
4. 明确传播行为与隔离级别，默认 `REQUIRED` + 数据库默认隔离级别即可，特殊场景显式声明。
5. 事务中捕获异常后若继续抛出，注意 `rollbackFor` 配置，避免异常被吞导致不回滚。

### 5.6 迁移与版本管理

1. 所有表结构变更必须通过**版本化迁移脚本**（如 Flyway / Liquibase）管理，禁止手工改生产库。
2. 迁移脚本按版本号顺序命名，只增不改，已执行的脚本禁止修改。
3. 每次迁移脚本必须可重复执行校验（幂等）或明确标注不可重复。
4. 变更脚本与代码同 PR 提交，交付文档中记录变更内容与回滚方案。

### 5.7 数据安全

1. 密码、令牌等敏感字段**必须加密存储**（如 BCrypt），禁止明文。
2. 手机号、身份证等 PII 字段按需脱敏展示，日志中禁止打印敏感字段。
3. 数据库账号最小权限原则：应用账号只授予业务所需 DML 权限，禁止 `DROP`/`GRANT` 等高危权限。
4. 生产库连接信息通过环境变量/配置中心注入，**禁止硬编码进代码或提交到仓库**。
5. 测试数据使用脱敏/伪造数据，禁止把生产数据导入开发环境。

### 5.8 ORM / Mapper 使用规范

1. 简单 CRUD 用 ORM，复杂统计/多表关联可写 XML/原生 SQL，但必须参数化。
2. 实体类与表结构一一对应，字段变更同步更新实体与迁移脚本。
3. 禁止在循环中逐条查询（N+1 问题），改用批量查询或 `IN`。
4. 逻辑删除的表，查询必须自动带 `deleted = 0` 条件（全局拦截或统一封装）。

---

## 六、数据验证规范（强制）

### 6.1 核心原则

1. **入口即校验**：所有外部输入（HTTP 请求体、Query/Path 参数、Header、上传文件、MQ 消息、定时任务入参）在进入业务逻辑前必须校验，禁止未校验直接落库或参与业务运算。
2. **前端校验不作为安全边界**：前端校验只提升体验，后端必须**独立、完整**再校验一遍。
3. **校验分层**：
   - 参数格式校验（非空、长度、类型、范围、正则）→ 入口层（DTO + 校验注解）；
   - 业务规则校验（唯一性、状态流转、权限、库存等）→ Service 层；
   - 数据一致性校验（外键存在、关联状态）→ Service / 数据库约束双保险。
4. **校验失败快速失败**：一次请求发现第一个非法参数即可返回，禁止在业务代码深层才暴露格式问题。
5. **错误信息可读**：返回明确字段名 + 原因，禁止只返回 "参数错误"。

### 6.2 参数校验实现（以 Java 技术栈为例）

```java
// ✅ DTO 上用校验注解，Controller 用 @Valid / @Validated 触发
public class UserCreateReq {
    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 32, message = "用户名长度需在 3~32 之间")
    private String username;

    @NotBlank(message = "手机号不能为空")
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式不正确")
    private String phone;

    @NotNull(message = "年龄不能为空")
    @Min(value = 0, message = "年龄不能小于 0")
    @Max(value = 150, message = "年龄不能大于 150")
    private Integer age;
}

@PostMapping("/users")
public Result<UserDto> create(@Valid @RequestBody UserCreateReq req) {
    return userService.create(req);
}
```

- 分组校验用 `@Validated(Group.class)`，不同场景（新增/修改）用不同校验组。
- 自定义校验逻辑实现 `ConstraintValidator`，禁止在 Controller 里写大段 if 校验。
- 校验注解的 `message` 必须是中文可读提示，禁止默认英文或空。

### 6.3 各类型数据校验要点

| 数据类型 | 必须校验内容 |
|----------|--------------|
| 字符串 | 非空、长度上下限、字符集/正则（手机、邮箱、身份证、URL）、XSS 敏感字符 |
| 数值 | 非空、类型、最小值/最大值、精度（金额保留位数）、非负 |
| 日期时间 | 格式、范围（开始 ≤ 结束）、时区 |
| 枚举/状态 | 必须属于合法枚举集合，禁止任意字符串落库 |
| ID 类 | 非空、正整数、存在性校验（业务层） |
| 集合/数组 | 非空、元素数量上限（防批量攻击）、元素逐个校验 |
| 文件 | 大小上限、扩展名白名单、MIME 类型、内容魔数校验 |
| 分页参数 | 页码 ≥ 1、每页条数有上限（如 ≤ 100），防深分页拖垮 DB |

### 6.4 业务规则校验

1. 唯一性校验（用户名、手机号、邮箱）在 Service 层查询 + 数据库唯一索引**双保险**，不能只靠代码查重（并发下会漏）。
2. 状态流转校验：明确合法状态机，非法流转直接抛 `BusinessException`。
3. 权限校验：数据归属、角色权限在 Service 层校验，禁止只靠前端隐藏按钮。
4. 关联存在性：外键关联数据必须校验存在且未被逻辑删除。
5. 幂等校验：重复提交类接口（下单、支付回调）必须做幂等键或唯一约束。

### 6.5 数据库层校验（最后防线）

1. 字段 `NOT NULL`、`UNIQUE`、`FOREIGN KEY`、`CHECK` 约束按需启用，作为应用层校验的兜底。
2. 字段长度、精度与 DTO 校验规则保持一致，避免应用层通过、数据库截断/报错。
3. 唯一索引必须存在，不能仅靠应用层 "先查再插"。

### 6.6 校验失败返回

- 统一由全局异常处理器捕获 `MethodArgumentNotValidException` / `BindException` / `ConstraintViolationException`；
- 返回 `code = 400`，`message` 为具体字段错误信息，`data = null`；
- 多字段错误时拼接或返回第一条，格式全项目统一。

```json
{
  "code": 400,
  "message": "用户名长度需在 3~32 之间",
  "data": null
}
```

### 6.7 测试要求

1. 每个校验规则必须有对应**测试用例**：合法值通过、边界值、非法值拒绝。
2. 必测场景：空值、超长、类型错误、越界、非法枚举、SQL/XSS 注入字符、超大集合、超大文件。
3. 校验测试用例必须全部通过后才能交付。
4. 启动应用测试应该在本地docker镜像测试，不需要启动本地测试，测试应该在镜像中进行

---

## 七、Spring 容器与启动规范（强制）

> 本章针对本项目（Spring Boot）启动期最常见、最难排查的容器错误。**每次涉及 Spring Bean 定义、依赖注入、配置类、AOP 的改动，交付前必须逐条自查,并在启动日志中确认无相关告警。**

### 7.1 循环依赖（Circular Dependency）

典型报错：`The dependencies of some of the beans in the application context form a cycle`、`BeanCurrentlyInCreationException`。

1. **禁止用“互相构造器注入”形成环**：A 构造器注入 B、B 构造器注入 A 一律不允许。
2. 出现循环依赖时**先改设计**,不要靠 `@Lazy` 临时打补丁掩盖：`@Lazy` 只可用于 BeanPostProcessor 依赖、回调型依赖等明确合理的延迟场景（见 7.2）。
3. 常见解法：抽取第三方 Bean 持有公共逻辑、用事件（`ApplicationEventPublisher`）解耦双向调用、把其中一方改为接口 + 回调。
4. `@Async` / `@Transactional` 代理类参与循环依赖时更容易出错,优先从设计上拆开。
5. 启动日志出现循环依赖相关 `WARN`/`ERROR` 不得交付,必须修复后重启验证。

### 7.2 BeanPostProcessor 提前初始化（BeanPostProcessorChecker 告警）

典型报错：`Bean 'xxx' is not eligible for getting processed by all BeanPostProcessors ... Is this bean getting eagerly injected/applied to a currently created BeanPostProcessor [yyy]?`

1. **BeanPostProcessor（BPP）不能用构造器直接注入业务 Bean**。容器必须先创建 BPP 再创建普通 Bean,直接注入会让依赖（及整条依赖链）被提前实例化、跳过后置处理,造成 AOP 代理、`@Async`、`@Transactional` 等失效。
2. BPP 依赖其它 Bean 时必须使用**延迟注入**：构造器参数加 `@Lazy`,或改为 `ObjectProvider<T>` / `BeanFactoryAware` 按需获取。
   - 本项目参考写法：`TodoAutoConfiguration(@Lazy ToolFactory toolFactory)`、`AgentToolAnnotationProcessor(@Lazy ToolFactory, @Lazy ObjectMapper)`。
3. BPP 本身若无需被代理,可用 `ROLE_INFRASTRUCTURE` 标记（实现 `PriorityOrdered` 或使用 `@Role(BeanDefinition.ROLE_INFRASTRUCTURE)`）。
4. 每次新增/修改 BPP 后**必须看启动日志**：出现 `BeanPostProcessorChecker` 告警视为未通过,按上述方式修复。

### 7.3 Bean 初始化顺序（@PostConstruct / ApplicationRunner）

1. **禁止在 `@PostConstruct` 里做“依赖其它 Bean 已初始化完毕”的假设**：Bean 创建顺序不保证,被依赖的 Bean 可能尚未完成增强。
2. 需要“所有 Bean 都就绪后”执行的逻辑,用 `ContextRefreshedEvent` 监听或 `ApplicationRunner` / `CommandLineRunner`,不要用 `@PostConstruct`。
   - 本项目参考：`AgentBootstrap` 把工具自动绑定放在 `onContextRefreshed(ContextRefreshedEvent)`,而非 `@PostConstruct`。
3. 静态字段持有 Spring Bean、静态块里取 Bean 一律禁止。
4. 初始化逻辑必须幂等：容器可能重启或刷新上下文,重复执行不能产生重复数据/重复注册。

### 7.4 Bean 名称冲突与组件扫描

1. 同一个接口/类**不要注册两个同名 Bean**：`ConflictingBeanDefinitionException`、`BeanDefinitionOverrideException` 一律视为错误,不得靠开启覆盖开关（`spring.main.allow-bean-definition-overriding=true`）掩盖。
2. `@MapperScan` / `@ComponentScan` 的扫描范围必须精确,禁止为图省事扫描整个父包导致重复注册或误扫其它模块（本项目曾因 `@MapperScan` 误扫 app.module 出错）。
3. 通过注解（如 `@Component`）和 `@Bean` 方法双重注册同一实例时,只保留一种方式。

### 7.5 AOP 代理失效（@Transactional / @Async / 切面）

1. **禁止同类内部方法自调用**触发 `@Transactional` / `@Async` / 自定义切面（代理绕不过去,注解不生效）；需要时拆到另一个 Bean,或通过 `AopContext.currentProxy()`（需显式开启暴露代理）。
2. 被代理的方法必须是 `public`,且所在类不能被 `final` 修饰、方法不能被 `final`/`static` 修饰。
3. `@Transactional` 只标注在 Service 层公开方法上,遵循第五章事务规范；`private` 方法上的 `@Transactional` 无效且禁止使用。
4. 因 7.2 的提前初始化导致代理未生成的 Bean,事务/异步同样失效——修 BPP 问题即修此类问题。
5. 涉及事务/异步的改动,必须写测试验证注解确实生效（事务回滚、异步线程切换）,不能只看“没报错”。

### 7.6 启动禁止出现严重 WARN / ERROR（强制）

**项目启动日志中不允许出现严重 WARN 或 ERROR。** 任何涉及 Spring Bean/依赖注入/配置类/AOP 的改动,必须在容器启动日志中逐项确认。

1. **以下属于严重项,出现任意一个即视为启动验证失败,必须修复后重启确认**：
   - `BeanPostProcessorChecker` 告警（BPP 提前初始化,见 7.2）；
   - 循环依赖相关 `WARN`/`ERROR`（见 7.1）；
   - Bean 创建/注入异常：`BeanCreationException` / `NoSuchBeanDefinitionException` / `UnsatisfiedDependencyException` / `BeanDefinitionOverrideException`；
   - **重复注册告警**：如 `Agent xxx 已存在，执行覆盖注册`、`ConflictingBeanDefinitionException`——同一 Bean/名称被注册两次,必须查清来源只保留一处（见 7.4）；
   - **MyBatis/组件扫描失败**：`Skipping MapperFactoryBean ...`、`No MyBatis mapper was found in ...`——扫描包配置错误或重复扫描（见 7.4）；
   - **AOP 代理异常告警**：`CglibAopProxy - Public final method ...`——说明有 final 方法所在类被意外代理（见 7.5）,检查它为何被代理,不要放任；
   - 任何 `ERROR` 级别日志。
2. **可接受的良性提示**（无需处理,但需在交付说明中列出以自证已逐条核对）：配置不全导致的功能降级提示（如 GitHub 仓库功能未配置）、第三方库 classpath 回退提示（如 netty DNS provider fallback）、可选目录不存在的提示（如 skills 目录）。若某条良性提示**由本次改动引入**,则仍须修复。
3. 验证方式：按第八章要求构建镜像并在容器中启动,抓取完整启动日志逐条核对上述清单；确认出现 `Started XxxApplication` 且耗时正常。
4. 上述任一条不满足,不得告知用户“完成”。

---

## 八、速查清单（提交前自检）

- [ ] 需求已拆分为功能点文档
- [ ] 代码符合项目架构，无特殊技巧
- [ ] 代码是生产级实现，无 demo / 占位 / 示例数据
- [ ] 代码范围符合模块职责，无无关功能代码
- [ ] 生产代码中无测试性代码（调试钩子、临时开关、试跑接口）
- [ ] 功能范围、接口契约、业务流程已在开工前核实清楚
- [ ] 关键日志已添加
- [ ] 测试用例全部通过
- [ ] API 文档分组合理
- [ ] `docs/frontend` 前端需求文档已生成
- [ ] 所有 REST 接口返回三段式响应，走统一工厂
- [ ] 无手工拼装 code 的写法
- [ ] 无 `Result<Object>` / `Map<String, Object>` 返回类型
- [ ] 数据库必填字段在实体与写入逻辑中全部赋值，无 `doesn't have a default value` 错误
- [ ] 表结构变更走迁移脚本，脚本与代码同 PR
- [ ] 无 `SELECT *`、无拼接 SQL、无无 `WHERE` 的更新/删除
- [ ] 索引、约束已显式命名
- [ ] 事务边界在 Service 层，事务内无远程调用
- [ ] 敏感字段已加密/脱敏，连接信息未硬编码
- [ ] 所有外部输入均有后端校验（DTO 注解 + Service 业务校验）
- [ ] 校验失败返回 400 + 可读中文提示，`data = null`
- [ ] 唯一性校验有数据库唯一索引兜底
- [ ] 分页、集合、文件均有数量/大小上限
- [ ] 校验规则有对应测试用例且全部通过
- [ ] 测试端口已关闭，接口均返回 200
- [ ] 无循环依赖（构造器互相注入）；未用 `@Lazy` 掩盖设计问题
- [ ] 新增/修改的 BeanPostProcessor 依赖已用 `@Lazy` 延迟注入，启动日志无 `BeanPostProcessorChecker` 告警
- [ ] 需全部 Bean 就绪后执行的逻辑放在 `ContextRefreshedEvent`/`ApplicationRunner`,不在 `@PostConstruct`
- [ ] 无 Bean 名称冲突、未靠 bean-definition-overriding 掩盖；`@MapperScan`/`@ComponentScan` 范围精确
- [ ] `@Transactional`/`@Async` 无同类自调用，代理类/方法非 final、方法为 public
- [ ] 启动日志**零严重 WARN/ERROR**：无 BPP 告警、无循环依赖、无 Bean 创建/注入异常、无重复注册、无 Mapper/组件扫描失败、无 CglibAopProxy 告警
- [ ] 启动日志中的良性提示已逐条核对并在交付说明中列出，无本次改动引入的告警
- [ ] Spring 相关改动已在启动日志确认：`Started XxxApplication` 且无容器告警/异常
- [ ] **测试已在 Docker 镜像中验证通过**（`mvn package` → `docker build` → 容器启动验证）
- [ ] 构建/部署命令已拆分为单步执行，未用 `&&` 串成长命令（避免终端卡死与失败点不可定位）
- [ ] 工作区无备份/临时/编译产物/调试日志文件
- [ ] 未安装软件（或已征得用户同意）
- [ ] 未读取项目外目录、未上传敏感数据

---

> **说明**：本规范已去除与特定项目绑定的包名和类名，保留通用约定。项目落地时，将「统一响应工厂类」「业务异常类」「全局异常处理器」替换为各项目实际的类名即可；数据库章节中的迁移工具（Flyway/Liquibase）、ORM 框架、校验注解（Jakarta Bean Validation）按项目实际技术栈替换。