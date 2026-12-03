# 用户管理前端需求文档

本文档说明「用户管理」模块的全部 RESTful API，供前端开发对接。

所有接口遵循统一的响应格式：

```json
{
  "code": 200,
  "message": "ok",
  "data": { ... }
}
```

HTTP 状态恒为 200（认证失败 401、权限不足 403 由安全框架直接返回），业务错误由 `code` 表达，失败时 `data` 为 `null`。

## 目录

- [背景与数据模型](#背景与数据模型)
- [接口约定](#接口约定)
- [接口清单](#接口清单)
  - [新建用户](#1-新建用户)
  - [更新用户](#2-更新用户)
  - [用户详情](#3-用户详情)
  - [用户分页列表](#4-用户分页列表)
  - [启用 / 禁用用户](#5-启用--禁用用户)
  - [重置密码](#6-重置密码)
  - [删除用户](#7-删除用户)
- [用户自助接口（非管理员）](#用户自助接口非管理员)
- [页面与交互建议](#页面与交互建议)
- [返回码约定](#返回码约定)

---

## 背景与数据模型

用户由两张表组成，对前端而言是一个整体：

| 表 | 内容 |
|----|------|
| `users` | 账号侧：`username`、`role`（user/admin）、`status`（enabled/disabled/deleted） |
| `user_profiles` | 档案侧：姓名、手机、邮箱、身份证、银行卡、开户行、职位、工资、招聘来源、入职日期、简历、扩展字段 |

要点：

1. **新建用户时管理员不设置密码**，系统统一给初始密码 `12345`，返回后应提示用户首次登录修改密码。
2. **身份证、银行卡落库加密**，接口只返回脱敏值（如 `1101**********1234`），前端无法回显明文。
   编辑时若用户未重新填写，请**不传该字段**（传空不传均视为不修改；传新值才会覆盖）。
3. **简历**有两种形态，可同时存在：
   - `resumeMarkdown`：简历正文（Markdown 文本），直接用 Markdown 编辑器编辑；
   - `resumeFileKey`：简历文件（PDF/Word 等）。先调 `POST /api/storage/upload` 上传，拿到 `objectKey`
     后填入该字段。下载复用 `GET /api/storage/download?key=<objectKey>`。
4. **招聘来源**取值：`campus` 校招 / `social` 社招 / `referral` 内推 / `headhunter` 猎头 /
   `internal` 内部转岗 / `other` 其他。
5. **禁用立即生效**：禁用或删除用户会立即清除该用户全部登录会话，其已签发的 token 下一次请求即 401。
6. **删除为逻辑删除**：档案标记删除、账号状态置 `deleted` 并释放原用户名，历史数据保留可追溯。

---

## 接口约定

- 前缀：`/api/admin/users`
- 鉴权：`Authorization: Bearer <token>`，且当前用户必须具备 `admin` 角色，否则 403。
- Swagger 分组：**用户管理**

---

## 接口清单

### 1. 新建用户

`POST /api/admin/users`

同时创建账号与员工档案。初始密码固定为 `12345`。

请求体：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| username | string | 是 | 3~50 位，仅字母/数字/下划线/点/短横线，全局唯一 |
| role | string | 否 | `user`（默认）/ `admin` |
| status | string | 否 | `enabled`（默认）/ `disabled` |
| realName | string | 否 | 真实姓名，≤50 |
| phone | string | 否 | 11 位手机号 |
| email | string | 否 | 邮箱，≤100 |
| idCard | string | 否 | 18 位身份证号 |
| bankCard | string | 否 | 16~19 位银行卡号 |
| bankName | string | 否 | 开户行，≤100 |
| position | string | 否 | 职位，≤100 |
| salary | number | 否 | 工资（元/月），≥0，最多两位小数 |
| recruitSource | string | 否 | 招聘来源枚举，见上 |
| entryDate | date | 否 | 入职日期，`yyyy-MM-dd` |
| resumeMarkdown | string | 否 | 简历 Markdown 正文 |
| resumeFileKey | string | 否 | 简历文件对象键，≤500 |
| ext1 / ext2 / ext3 | string | 否 | 预留扩展字段，各 ≤500 |

示例：

```json
{
  "username": "zhaoliu",
  "role": "user",
  "realName": "赵六",
  "phone": "13800138000",
  "position": "后端工程师",
  "salary": 25000.50,
  "recruitSource": "referral",
  "entryDate": "2024-03-01",
  "resumeMarkdown": "# 赵六\n\n## 技能\nJava / Spring"
}
```

响应：

```json
{ "code": 200, "message": "ok", "data": { "id": 14 } }
```

错误：`400 用户名已存在：xxx`、`400 手机号格式不正确` 等校验信息。

---

### 2. 更新用户

`PUT /api/admin/users/{id}`

**只更新请求中出现的字段**，未传字段保持原值。账号状态请勿在此变更（走启用/禁用接口）。

请求体：除 `username`、`status` 外，字段同「新建用户」，全部可选。

响应：`{ "code": 200, "message": "ok", "data": null }`

错误：`404 用户不存在`

---

### 3. 用户详情

`GET /api/admin/users/{id}`

响应 `data`：

| 字段 | 类型 | 说明 |
|------|------|------|
| id | number | 用户ID |
| username | string | 用户名 |
| role | string | user/admin |
| status | string | enabled/disabled |
| realName | string | 姓名 |
| phone | string | 手机号 |
| email | string | 邮箱 |
| idCard | string | 身份证**脱敏值** |
| bankCard | string | 银行卡**脱敏值** |
| bankName | string | 开户行 |
| position | string | 职位 |
| salary | number | 工资 |
| recruitSource | string | 招聘来源 |
| entryDate | date | 入职日期 |
| resumeMarkdown | string | 简历正文 |
| resumeFileKey | string | 简历文件对象键 |
| ext1 / ext2 / ext3 | string | 扩展字段 |
| createdAt / updatedAt | datetime | 档案创建/更新时间 |

错误：`404 用户不存在`（已删除用户同样返回 404）

---

### 4. 用户分页列表

`GET /api/admin/users`

查询参数：

| 参数 | 类型 | 默认 | 说明 |
|------|------|------|------|
| page | int | 1 | 页码，小于 1 按 1 |
| pageSize | int | 20 | 每页条数，上限 100 |
| username | string | - | 关键词，匹配用户名 / 姓名 / 手机号 |
| role | string | - | 按角色精确过滤 |
| status | string | - | 按状态精确过滤 |
| position | string | - | 按职位精确过滤 |
| recruitSource | string | - | 按招聘来源精确过滤 |

**已删除用户不会出现在列表中。**

响应 `data`（`PageResult`）：

```json
{
  "records": [ { /* 同详情字段 */ } ],
  "total": 13,
  "current": 1,
  "size": 5,
  "pages": 3
}
```

示例：

```
GET /api/admin/users?page=1&pageSize=5
GET /api/admin/users?username=赵六
GET /api/admin/users?position=后端工程师
```

> 注意：中文查询参数需做 URL 编码（`encodeURIComponent`），否则服务端会返回 400。

---

### 5. 启用 / 禁用用户

`PUT /api/admin/users/{id}/status`

请求体：

```json
{ "status": "disabled" }
```

`status` 仅接受 `enabled` / `disabled`。

响应：`{ "code": 200, "message": "ok", "data": null }`

行为说明：

- **禁用**：更新状态 → 清除该用户全部登录会话 → 其已签发 token 立即失效（下次请求 401）→ 再次登录返回
  `403 账号已被禁用，请联系管理员`。
- **启用**：恢复登录能力，无需其他操作。
- 状态相同时不写库，直接返回成功。

错误：`400 状态不合法，仅支持 enabled/disabled`、`404 用户不存在`、`400 用户已删除，无法变更状态`

---

### 6. 重置密码

`PUT /api/admin/users/{id}/password`

请求体：

```json
{ "newPassword": "newpass123" }
```

`newPassword` 长度 5~64。重置后该用户所有登录会话立即失效，需用新密码重新登录。

响应：`{ "code": 200, "message": "ok", "data": null }`

错误：`404 用户不存在`

---

### 7. 删除用户

`DELETE /api/admin/users/{id}`

逻辑删除：

- 档案 `user_profiles.deleted` 置 1；
- 账号 `users.status` 置 `deleted`，用户名改为 `原名#deleted#ID` 以释放原用户名；
- 立即清除该用户全部登录会话，已删除用户无法登录。

响应：`{ "code": 200, "message": "ok", "data": null }`

错误：`404 用户不存在`

---

## 用户自助接口（非管理员）

登录用户维护**自己**的信息，**不需要 admin 角色**（与上面的 `/api/admin/users/**` 严格区分）。

用户身份由后端从 JWT 取，**不接受前端传 userId**，无法越权改他人资料。

### 查看我的信息

`GET /api/users/me`

响应 `data` 同「用户详情」（身份证、银行卡为脱敏值）。

### 修改我的信息

`PUT /api/users/me`

**可自改字段**：

| 字段 | 类型 | 说明 |
|------|------|------|
| realName | string | 真实姓名，≤50 |
| phone | string | 11 位手机号 |
| email | string | 邮箱，≤100 |
| idCard | string | 18 位身份证号 |
| bankCard | string | 16~19 位银行卡号 |
| bankName | string | 开户行，≤100 |
| resumeMarkdown | string | 简历 Markdown 正文 |
| resumeFileKey | string | 简历文件对象键（先上传拿 objectKey） |
| ext1 / ext2 / ext3 | string | 扩展字段，各 ≤500 |

**不可自改**（`role`、`status`、`salary`、`position`、`recruitSource`、`entryDate`）：
这些字段不在请求体中，前端即使传入也会被忽略，避免本人提权、自涨薪资或解禁账号。
上述字段只能由管理员在后台接口维护。

只更新请求中出现的字段，未传保持原值。响应：`{ "code": 200, "message": "ok", "data": null }`。

**前端交互**：个人中心页展示脱敏的身份证/银行卡；编辑时留空表示不修改；
薪资与职位以只读方式展示（标注“由 HR 维护”）。

---

## 页面与交互建议

**列表页**

- 顶部筛选：关键词（用户名/姓名/手机号）、角色、状态、职位、招聘来源；
- 表格列：用户名、姓名、手机号、职位、招聘来源、工资、状态（状态用 Tag 区分 启用/禁用）、操作；
- 操作列：编辑、启用/禁用（二次确认）、重置密码（弹窗输入）、删除（二次确认并提示“逻辑删除，不可恢复”）；
- 分页用 `total` / `current` / `size` / `pages`，筛选变化时重置到第 1 页。

**新建/编辑抽屉或弹窗**

- 账号信息：用户名（新建可编辑，编辑时只读）、角色；
- 基础档案：姓名、手机、邮箱、职位、工资、招聘来源（下拉）、入职日期；
- 敏感信息：身份证、银行卡、开户行。编辑态展示脱敏值，只有用户主动输入新值时才提交；
- 简历：Tabs 切换「Markdown 文本」与「附件上传」。附件先调 `/api/storage/upload` 拿 `objectKey` 填入
  `resumeFileKey`，展示可下载链接；
- 扩展字段 ext1~ext3 作为“其他信息”折叠面板，默认可留空。

**状态相关文案**

- 禁用确认：“禁用后该用户将立即退出登录，确认继续？”
- 删除确认：“删除后该用户立即下线且无法登录，确认删除？”
- 新建成功：“用户创建成功，初始密码为 12345，请提醒用户及时修改。”

---

## 返回码约定

| code | 含义 |
|------|------|
| 200 | 成功 |
| 400 | 参数或业务校验失败（用户名重复、格式错误、状态非法等） |
| 401 | 未登录 / token 失效（含被禁用、已删除、已改密） |
| 403 | 无权限（非 admin 访问管理接口）；登录时表示账号被禁用 |
| 404 | 用户不存在或已删除 |
| 500 | 服务器内部错误 |
