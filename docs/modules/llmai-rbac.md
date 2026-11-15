# llmai-rbac 模块开发文档

> 基于角色的访问控制（RBAC）模块：多角色、角色分组、用户-角色授权、API 权限点。
> 本文说明职责边界、代码结构、数据表、鉴权模型与已知约束，
> 前端契约另见 [`../frontend/RBAC_API_REQUIREMENT.md`](../frontend/RBAC_API_REQUIREMENT.md)。

---

## 1. 模块结构

`llmai-rbac` 是独立 Maven 模块，与 `llmai-mes`/`llmai-oa` 不同之处在于：
**Entity 与 Mapper 放在本模块内**（而非 `llmai-common`），原因是 RBAC 是
跨业务模块的横向能力，与公共库解耦、避免污染 common 的 db 包。

```
llmai-rbac/                                     ← 业务层（本模块）
└── src/main/java/com/yangyun/llmai/rbac/
    ├── dto/
    │   └── RbacDtos.java                        # 角色分组/角色/权限点/授权 请求响应
    ├── entity/                                  # 实体（@TableName 映射）
    │   ├── RbacRoleGroupEntity.java              → rbac_role_group
    │   ├── RbacRoleEntity.java                   → rbac_role
    │   ├── RbacUserRoleEntity.java               → rbac_user_role
    │   └── RbacApiPermissionEntity.java          → rbac_api_permission
    ├── mapper/                                  # Mapper（继承 BaseMapper + 少量 @Select）
    │   ├── RbacRoleGroupMapper.java
    │   ├── RbacRoleMapper.java                   # 含 selectRoleCodesByUserId 关联查询
    │   ├── RbacUserRoleMapper.java
    │   └── RbacApiPermissionMapper.java
    └── service/
        └── RbacService.java                      # 角色分组/角色/授权/权限点 CRUD + 鉴权判定

app/src/main/java/com/yangyun/app/              ← HTTP 层 + 安全层（不在本模块内）
├── controller/RbacController.java                # /api/admin/rbac/** 管理接口
└── security/RbacPermissionFilter.java            # 请求鉴权过滤器（方案 A）

app/src/main/resources/sql/schema.sql             # 建表语句（RBAC 4 表）
app/src/main/resources/sql/migrations/003_rbac.sql# 旧库补丁（手工执行）
```

### 1.1 为什么 Entity / Mapper 放在 llmai-rbac 而非 llmai-common

`llmai-common` 目前只放「公共库基础」：Web 响应、JWT、`db.entity`/`db.mapper`
（业务表的映射）。RBAC 是独立的安全横切模块，若把其实体塞进 common 的
`db.entity`，会让公共库反向依赖安全设计。故独立成模块、自带映射类，
通过 `@MapperScan` 并入扫描范围。

### 1.2 与 common 的 JWT / Security 关系

- `llmai-common` 的 `JwtService` 新增了**多角色签发**重载（写入 `roles` 数组），
  这是对公共库的最小增量，保持向后兼容（`role` 字段仍保留）。
- `app` 的 `SecurityConfig` 新增 `RbacPermissionFilter`，在认证后对 `/api/**`
  做权限点匹配。

---

## 2. 鉴权模型（方案 A）

**方案 A：按「接口路径模板 → 允许角色集合」绑定。**

1. **多角色**：用户与角色多对多（`rbac_user_role`）。登录时把 `users.role`
   （主角色）与 `rbac_user_role` 附加角色合并成 `roles` 数组写入 JWT claims，
   同时保留 `role` 字段兼容旧前端。
2. **角色分组**：`rbac_role_group` 仅用于后台组织管理，**不参与鉴权逻辑**。
3. **API 权限点**：`rbac_api_permission` 维护「HTTP 方法 + Ant 路径模板 →
   允许角色编码集合」。请求到达 `/api/**` 时 `RbacPermissionFilter` 匹配权限点，
   命中则校验用户角色集合与允许角色集合是否有交集，有则放行、无则 `403`。
4. **超管**：用户拥有 `admin` 角色时直接放行所有受保护接口。

**默认行为（重要，保证无回归）：**
- 不配置任何权限点时，`RbacPermissionFilter` 不拦截任何请求（保持「登录即可用」）。
- 只有管理员为接口配置权限点后，该接口才受细粒度角色控制。
- `SecurityConfig` 仍保留 `admin` 硬编码：`/api/admin/**`、`/api/bot/admin/**` 必须 ADMIN。

---

## 3. 数据表

四张表均为 `InnoDB` + `utf8mb4`，无外键（用户 ID 由 `users.id` 逻辑关联）。
建表语句见 `app/src/main/resources/sql/schema.sql`，
旧库补丁见 `migrations/003_rbac.sql`（手工执行一次，幂等）。

| 表名 | 行粒度 |
|---|---|
| `rbac_role_group` | 一个角色分组 |
| `rbac_role` | 一个角色（归属某个分组，可空） |
| `rbac_user_role` | 用户-角色关联（多对多） |
| `rbac_api_permission` | 一个接口权限点 |

关系：`rbac_role.group_id → rbac_role_group.id`、
`rbac_user_role.user_id → users.id`、`rbac_user_role.role_id → rbac_role.id`，
均为逻辑关联，**数据库不建外键**。

**种子数据（幂等 INSERT IGNORE）：**
- `rbac_role_group`：`platform`（平台管理组）
- `rbac_role`：`admin`（超管，builtin=1）、`user`（普通用户，builtin=1）

---

## 4. 响应约定

全部走统一三段式（见根 `AGENTS.md` §6）：

```json
{ "code": 200, "message": "ok", "data": { ... } }
```

- 新建接口返回 `data.id`（`IdResponse`）
- 缺失资源 → `BusinessException.notFound` → `code=404`
- 编码重复 / 组下有角色 / 删除内置或已授权角色 → `BusinessException.badRequest` → `code=400`
- 权限点未命中 / 无权限 → `403`（HTTP 状态 403 + `{"code":403}`）

---

## 5. 测试

`llmai-rbac/src/test/java/com/yangyun/llmai/rbac/service/` 下按 Service 分文件，
使用 Mockito mock Mapper，不启动 Spring 容器：

| 测试类 | 用例数 | 关注点 |
|---|---|---|
| `RbacServiceTest` | 16 | 角色分组 CRUD、角色 CRUD、内置/已授权角色禁删、覆盖式授权、权限点方法优先匹配、ALL 兜底、未命中、角色交集放行/拦截、空角色放行 |

```bash
mvn -pl llmai-rbac -am test
```

---

## 6. 已知约束

1. **`admin` 超管在过滤器层面放行**：`RbacPermissionFilter` 中用户拥有
   `admin` 角色时跳过权限点校验。若未来需要「admin 也受权限点约束」需调整此逻辑。
2. **`users.role` 与 RBAC 角色的主从关系**：主角色 `users.role` 始终合并进
   `roles` 数组；用户即使被清空 RBAC 附加角色，仍保有 `users.role` 主角色。
3. **权限点按「路径模板」匹配**，非精确路径。同一条权限点会作用于其下所有
   子路径（`/api/mes/work-orders/**` 覆盖所有子接口），如需更细需按具体路径配多条。
4. **`/auth/me` 暂未返回 `roles` 数组**：前端如需展示多角色，需在 `CurrentUserResponse`
   上扩展 `roles` 字段（最小改动）。
5. **过滤器按请求实时查 `rbac_api_permission` 全表**：权限点数量较大时建议后续
   加缓存/索引，当前规模可忽略。

---

## 7. 接口清单（管理端）

`/api/admin/rbac/**`，全部需 `ADMIN` 角色（由 `SecurityConfig.hasRole("ADMIN")` 保护）。

| 方法 | 路径 | 描述 |
|---|---|---|
| GET/POST | `/api/admin/rbac/role-groups` | 角色分组列表 / 新建 |
| PUT/DELETE | `/api/admin/rbac/role-groups/{id}` | 更新 / 删除（组下有角色 400） |
| GET/POST | `/api/admin/rbac/roles` | 角色列表（可按 groupId 过滤）/ 新建 |
| PUT/DELETE | `/api/admin/rbac/roles/{id}` | 更新 / 删除（内置/已授权 400） |
| GET | `/api/admin/rbac/users/{userId}/roles` | 查询用户已绑定角色 |
| PUT | `/api/admin/rbac/users/{userId}/roles` | 批量授权（覆盖式） |
| GET/POST | `/api/admin/rbac/api-permissions` | 权限点列表 / 新建 |
| PUT/DELETE | `/api/admin/rbac/api-permissions/{id}` | 更新 / 删除 |

Swagger 分组：管理接口落在「后台管理」（admin 分组）。