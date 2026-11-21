# 角色权限管理（RBAC）前端需求文档

本文档说明「基于角色的访问控制（RBAC）」模块的所有 RESTful API 接口，以及前端做多角色权限全局测试的步骤。

所有接口遵循统一的响应格式：
```json
{
  "code": 200,
  "message": "ok",
  "data": { ... }   // 业务数据；失败时为 null
}
```

## 目录
- [背景与鉴权模型](#背景与鉴权模型)
- [接口约定](#接口约定)
- [角色分组接口](#角色分组接口)
- [角色接口](#角色接口)
- [用户-角色授权接口](#用户-角色授权接口)
- [API 权限点接口](#api-权限点接口)
- [全局测试指引（前端配合）](#全局测试指引前端配合)
- [返回码约定](#返回码约定)

---

## 背景与鉴权模型

原系统只有 `user` / `admin` 两种角色，且 OA/MES 等业务接口**登录即可用**，无细粒度权限控制。
本次引入 RBAC（基于角色的访问控制）补齐多角色 + 角色分组 + 按接口权限点控制。

**鉴权模型（方案 A）：**
1. **多角色**：用户与角色多对多（`rbac_user_role` 中间表）。登录时把 `users.role`（主角色）
   与 RBAC 附加角色合并成 `roles` 数组写入 JWT。
2. **角色分组**：角色可归属到分组（`rbac_role_group`），仅用于后台组织管理，不影响鉴权逻辑。
3. **API 权限点**：维护一张「HTTP 方法 + 路径模板 → 允许角色集合」映射（`rbac_api_permission`）。
   请求到达 `/api/**` 时，后端用路径模板匹配权限点；命中则校验用户角色与允许角色集合是否有交集，
   有则放行，无则 `403`。
4. **超管**：用户拥有 `admin` 角色时，可访问所有受保护接口（直接放行）。

**默认行为（重要）：**
- 不配置任何 API 权限点时，RBAC 过滤器**不拦截任何请求**，保持「登录即可用」的现状，无回归。
- 只有管理员在后台为某接口配置了权限点后，该接口才受细粒度角色控制。
- 后端 `SecurityConfig` 仍保留 `admin` 硬编码规则：`/api/admin/**`、`/api/bot/admin/**` 必须 ADMIN。

**JWT claims 变化：**
- 新增 `roles` 数组（合并后的角色编码集合，小写）。
- 保留 `role` 字段（主角色）兼容旧前端。
- 前端读取 `data.role` 或新的 `roles` 数组均可；建议后续统一用 `roles` 数组。

---

## 接口约定

- **基础路径**：`/api/admin/rbac/**`（全部需 `ADMIN` 角色，走 HTTP 401/403）。
- 所有写操作返回 `data.id`（新建记录主键）或仅 `message`。
- 所有参数校验失败返回 `code=400`，`data=null`。

---

## 角色分组接口

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/api/admin/rbac/role-groups` | 角色分组列表（含每组角色数） | 无 | `RoleGroupResponse[]` |
| POST | `/api/admin/rbac/role-groups` | 新建角色分组 | Body: `CreateRoleGroupRequest` | `{ "id": Long }` |
| PUT | `/api/admin/rbac/role-groups/{id}` | 更新角色分组 | Path: `id`<br>Body: `UpdateRoleGroupRequest` | 无数据（仅 message） |
| DELETE | `/api/admin/rbac/role-groups/{id}` | 删除角色分组（组下有角色时 400） | Path: `id` | 无数据（仅 message） |

**RoleGroupResponse**
```json
{
  "id": 1,
  "code": "platform",
  "name": "平台管理组",
  "sortOrder": 1,
  "remark": null,
  "roleCount": 2
}
```

**CreateRoleGroupRequest**
```json
{ "code": "mes", "name": "制造组", "sortOrder": 2, "remark": "可选" }
```
- `code` 必填（≤50），`name` 必填（≤100）；`code` 全局唯一，重复 400。

---

## 角色接口

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/api/admin/rbac/roles` | 角色列表（可按分组过滤） | Query: `groupId` (可选) | `RoleResponse[]` |
| POST | `/api/admin/rbac/roles` | 新建角色 | Body: `CreateRoleRequest` | `{ "id": Long }` |
| PUT | `/api/admin/rbac/roles/{id}` | 更新角色 | Path: `id`<br>Body: `UpdateRoleRequest` | 无数据（仅 message） |
| DELETE | `/api/admin/rbac/roles/{id}` | 删除角色（内置/已授权角色 400） | Path: `id` | 无数据（仅 message） |

**RoleResponse**
```json
{
  "id": 1,
  "code": "admin",
  "name": "管理员",
  "groupId": null,
  "builtin": 1,
  "remark": null,
  "createdAt": 1762128000000,
  "updatedAt": 1762128000000
}
```
- `builtin`: `1` = 内置角色（不可删除），`0` = 自定义。
- **内置种子角色**：`admin`（超管）、`user`（普通用户）。建表时自动写入。

**CreateRoleRequest**
```json
{ "code": "planner", "name": "计划员", "groupId": 2, "remark": "可选" }
```
- `code` 必填（≤50）且全局唯一；`groupId` 指向的角色分组必须存在。

---

## 用户-角色授权接口

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/api/admin/rbac/users/{userId}/roles` | 查询用户已绑定的角色 | Path: `userId` | `RoleResponse[]` |
| PUT | `/api/admin/rbac/users/{userId}/roles` | 给用户批量绑定角色（覆盖式） | Path: `userId`<br>Body: `AssignRolesRequest` | 无数据（仅 message） |

**AssignRolesRequest**
```json
{ "userId": 1, "roleIds": [1, 2, 3] }
```
- `roleIds` 为角色 ID 数组；**覆盖式**：会先清空该用户旧角色再绑定新角色。
- `roleIds` 传空数组 = 清空该用户的所有 RBAC 附加角色（主角色 `users.role` 不受影响）。

---

## API 权限点接口

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/api/admin/rbac/api-permissions` | 权限点列表（可按方法/路径过滤） | Query: `method`、`path` (可选) | `ApiPermissionResponse[]` |
| POST | `/api/admin/rbac/api-permissions` | 新建权限点 | Body: `CreateApiPermissionRequest` | `{ "id": Long }` |
| PUT | `/api/admin/rbac/api-permissions/{id}` | 更新权限点 | Path: `id`<br>Body: `UpdateApiPermissionRequest` | 无数据（仅 message） |
| DELETE | `/api/admin/rbac/api-permissions/{id}` | 删除权限点 | Path: `id` | 无数据（仅 message） |

**ApiPermissionResponse**
```json
{
  "id": 1,
  "method": "GET",
  "path": "/api/mes/work-orders/**",
  "allowedRoles": "planner,viewer",
  "description": "工单查询",
  "createdAt": 1762128000000,
  "updatedAt": 1762128000000
}
```

**CreateApiPermissionRequest**
```json
{ "method": "GET", "path": "/api/mes/work-orders/**", "allowedRoles": "planner,viewer", "description": "可选" }
```

**字段说明：**
- `method`: `GET/POST/PUT/DELETE/PATCH/ALL`（`ALL` 表示任意方法）。
- `path`: Ant 风格路径模板，`**` 匹配多级，`*` 匹配单级。如 `/api/mes/work-orders/**`。
- `allowedRoles`: 允许访问的角色编码集合，逗号分隔；**空串表示任意登录用户可访问**。

---

## 全局测试指引（前端配合）

> 目标：验证「多角色登录 → 不同用户访问同一接口得到不同结果」。

### 准备步骤
1. **创建角色**：用管理员调用 `POST /api/admin/rbac/roles` 创建业务角色，如：
   ```json
   { "code": "planner", "name": "计划员", "groupId": null }
   ```
2. **注册两个测试用户**：`POST /api/auth/register` 注册 `user_a`、`user_b`（普通用户）。
3. **给用户绑角色**：用管理员调用 `PUT /api/admin/rbac/users/{user_a_id}/roles`，把 `planner` 角色绑给 `user_a`。
4. **配置 API 权限点**：给某个业务接口配权限点，如：
   ```json
   { "method": "GET", "path": "/api/mes/work-orders/**", "allowedRoles": "planner" }
   ```

### 测试用例
| 场景 | 操作 | 预期 |
|------|------|------|
| 未登录访问受保护接口 | 不带 token 调 `GET /api/mes/work-orders` | HTTP 401 + `{"code":401}` |
| 普通用户无权限 | `user_b` 登录后调 `GET /api/mes/work-orders` | HTTP 403 + `{"code":403}` |
| 有角色用户放行 | `user_a` 登录后调 `GET /api/mes/work-orders` | HTTP 200 + `{"code":200,"data":[...]}` |
| 超管放行 | `admin` 登录后调任意 `/api/**` | HTTP 200 |
| 管理接口鉴权 | 非 admin 调 `POST /api/admin/rbac/roles` | HTTP 403 |
| 权限点空角色 | 配置 `allowedRoles=""` 的接口 | 任意登录用户可访问 |

### 前端需要处理
1. **登录态角色读取**：登录响应 `data.role` 是主角色；JWT 中 `roles` 数组是多角色全集。
   建议调用 `GET /api/auth/me` 获取实时信息（如需展示多角色，可后续扩展 `/api/auth/me` 返回 `roles`）。
2. **按钮/菜单显隐**：可按角色编码控制是否显示「后台管理」入口（`admin`）或业务操作按钮（`planner` 等）。
3. **权限不足提示**：收到 HTTP 403（body.code=403）时统一提示「无权限访问」，不要当作系统错误。

---

## 返回码约定

| code | 说明 |
|------|------|
| 200 | 成功 |
| 400 | 参数校验失败 / 业务冲突（如编码重复、组下有角色、删除内置角色） |
| 401 | 未认证（HTTP 状态也为 401） |
| 403 | 无权限（HTTP 状态也为 403），message 提示「需要管理员权限或对应角色权限」 |
| 404 | 资源不存在 |
| 500 | 系统错误 |

> 业务错误（400/404/500）HTTP 状态恒为 200，错误码在 body.code；401/403 例外，同时体现为 HTTP 状态。