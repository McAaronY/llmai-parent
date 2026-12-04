# RBAC 多角色功能测试文档

> 本文记录对 RBAC（基于角色的访问控制）模块的多角色功能测试：9 类业务角色、
> 9 个测试账号、API 权限点配置、以及端到端验证结果。
> 适用于验证「角色分组 + 多角色授权 + 按接口权限点控制」是否按预期工作。

## 测试环境

- 数据库：TiDB Cloud（.env 中的 MYSQL_* 配置），库 `llmai_serverhub`
- 应用：`mvn -pl app spring-boot:run`（dev profile，自动加载 .env），端口 8081
- 管理账号：`xiaoyang` / `admin12345`（内置 admin，超管）

## 一、测试角色（rbac_role）

启动时 `SchemaInitializer` 已注入内置角色 `admin`、`user`。
本次测试在数据库中新增 9 个业务角色：

| 角色编码 | 角色名 | 角色ID(实测) |
|----------|--------|--------------|
|`admin`| 超级管理员| 
| `quality` | 质检员 | 30003 |
| `staff` | 普通员工 | 30004 |
| `technician` | 技术员 | 30005 |
| `finance` | 财务员 | 30006 |
| `clerk` | 文员 | 30007 |
| `warehouse` | 仓库管理员 | 30008 |
| `sales` | 销售员 | 30009 |
| `follower` | 跟单员 | 30010 |
| `ceo` | CEO | 30011 |

> 注：角色 ID 为本次测试实测值（自增），重建环境后可能不同，以实际查询为准。

## 二、测试账号

9 个账号均通过 `POST /api/auth/register` 注册，密码统一 `Test12345`，
随后通过 `PUT /api/admin/rbac/users/{userId}/roles` 绑定角色（覆盖式）。

| 测试账号 | 绑定角色 | 用户ID(实测) |
|----------|----------|--------------|
| `t_quality` | quality | 150001 |
| `t_staff` | staff | 150002 |
| `t_tech` | technician | 150003 |
| `t_finance` | finance | 150004 |
| `t_clerk` | clerk | 150005 |
| `t_warehouse` | warehouse | 150006 |
| `t_sales` | sales | 150007 |
| `t_follower` | follower | 150008 |
| `t_ceo` | ceo | 150009 |

## 三、API 权限点配置（rbac_api_permission）

| 权限点ID | 方法 | 路径模板 | 允许角色 |
|----------|------|----------|----------|
| 1 | GET | `/api/mes/quality-inspections/**` | quality |
| 2 | ALL | `/api/oa/attendance/**` | staff |
| 3 | ALL | `/api/oa/leave-requests/**` | staff |
| 4 | ALL | `/api/mes/work-orders/**` | technician,warehouse |
| 5 | ALL | `/api/mes/production-plans/**` | finance,warehouse |
| 6 | ALL | `/api/oa/announcements/**` | clerk |
| 7 | ALL | `/api/blog/**` | sales |
| 8 | GET | `/api/mes/work-orders/**` | technician,follower,warehouse |
| 9 | ALL | `/api/mes/**` | ceo |
| 10 | ALL | `/api/oa/**` | ceo |

**设计要点：**
- 同一路径可配置多条权限点（如工单 id=4 写 + id=8 读）；匹配时**最具体路径优先**，
  同路径长度**方法精确匹配优先于 ALL**。
- `admin`、`ceo` 为超管/最高业务角色，跳过权限点校验直接放行业务接口；
  管理接口（`/api/admin/**`）仍需 `admin`（SecurityConfig.hasRole("ADMIN")）。

## 四、验证结果（实测）

> HTTP 状态码。`200`=放行，`403`=权限不足被拦，`401`=未认证。

| 场景 | 预期 | 实测 |
|------|------|------|
| 未登录访问 `/api/mes/work-orders` | 401 | ✅ 401 |
| 质检员访问质检 `/api/mes/quality-inspections` | 200 | ✅ 200 |
| 质检员访问工单 `/api/mes/work-orders` | 403 | ✅ 403 |
| 普通员工访问考勤 `/api/oa/attendance` | 200 | ✅ 200 |
| 普通员工访问质检 | 403 | ✅ 403 |
| 技术员访问工单 | 200 | ✅ 200 |
| 技术员访问质检 | 403 | ✅ 403 |
| 财务员访问生产计划 | 200 | ✅ 200 |
| 财务员访问工单 | 403 | ✅ 403 |
| 文员访问公告 | 200 | ✅ 200 |
| 文员访问工单 | 403 | ✅ 403 |
| 仓库管理员访问工单 | 200 | ✅ 200 |
| 仓库管理员访问生产计划 | 200 | ✅ 200 |
| 仓库管理员访问质检 | 403 | ✅ 403 |
| 销售员访问博客 `/api/blog/posts` | 200 | ✅ 200 |
| 销售员访问工单 | 403 | ✅ 403 |
| 跟单员访问工单 | 200 | ✅ 200 |
| CEO 访问 OA 公告 | 200 | ✅ 200 |
| CEO 访问 MES 工单 | 200 | ✅ 200 |
| 普通员工访问管理接口 `/api/admin/rbac/roles` | 403 | ✅ 403 |
| CEO 访问管理接口 | 403 | ✅ 403 |

**全部用例通过。**

## 五、验证中发现并修复的问题

1. **权限点遮蔽（代码缺陷）**：`findMatchingPermission` 原实现「第一个匹配生效」，
   导致宽泛权限点（如 `/api/oa/**`）被更具体权限点（如 `/api/oa/announcements/**`）遮蔽，
   CEO 访问被误拦。已改为**最具体路径优先**（path 越长越具体，同长方法精确优先）。
2. **CEO 全访问**：新增 `RbacService.CEO_ROLE` 与 `isSuperRole`，让 `ceo` 与 `admin`
   一样跳过业务权限点校验（管理接口仍仅 admin）。
3. **权限点配置冲突（数据，非代码）**：技术员/跟单员/仓库管理员共用工单读权限，
   需把相关角色并入同一条 GET 权限点，否则方法精确匹配会互相遮蔽。

## 六、快速复用

在重建后的环境（表已建、角色已注入）执行以下脚本即可快速重建测试数据：

```bash
# 1. admin 登录拿 token
TOKEN=$(curl -s -X POST http://localhost:8081/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"xiaoyang","password":"admin1234"}' | python3 -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

# 2. 建 9 角色（code, name）
for e in "quality:质检员" "staff:普通员工" "technician:技术员" "finance:财务员" \
         "clerk:文员" "warehouse:仓库管理员" "sales:销售员" "follower:跟单员" "ceo:CEO"; do
  code=${e%%:*}; name=${e##*:}
  curl -s -X POST http://localhost:8081/api/admin/rbac/roles -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' -d "{\"code\":\"$code\",\"name\":\"$name\"}"
done

# 3. 注册 9 账号
for u in t_quality t_staff t_tech t_finance t_clerk t_warehouse t_sales t_follower t_ceo; do
  curl -s -X POST http://localhost:8081/api/auth/register -H 'Content-Type: application/json' \
    -d "{\"username\":\"$u\",\"password\":\"Test12345\"}"
done
```

> 绑定角色需先查各账号 user_id（登录后解 JWT 的 user_id claim），再逐个
> `PUT /api/admin/rbac/users/{userId}/roles` 绑定，见上文 §二 的映射。