# 登录会话落 Redis —— 前端对接说明

## 1. 变更概览

| 项 | 变更前 | 变更后 |
|---|---|---|
| `POST /api/auth/login` | 只签发 JWT | 响应结构**不变**，后端额外把登录信息写入 Redis |
| `POST /api/auth/logout` | 不存在 | **新增**，删除服务端会话，token 立即失效 |
| 401 语义 | token 无效/过期 | 额外包含：已登出、已改密、会话过期 |

前端接口调用方式、登录响应字段（`data.token` / `data.expires` / `data.role`）均不变，**无需改造登录逻辑**。

## 2. 新增接口：退出登录

```
POST /api/auth/logout
Authorization: Bearer <token>
```

成功响应（HTTP 200）：

```json
{ "code": 200, "message": "已退出登录", "data": null }
```

失败响应（未携带 token）：

```json
{ "code": 400, "message": "未登录", "data": null }
```

## 3. 401 提示文案

| message | 含义 | 前端处理 |
|---|---|---|
| `Session expired, please login again` | 服务端会话不存在（已登出 / 过期 / 已改密） | 清 token → 跳登录页 |
| `Password changed, please login again` | 密码已修改，旧 token 失效 | 清 token → 跳登录页 |
| `User does not exist` | 用户已被删除（Redis 降级时的兜底提示） | 清 token → 跳登录页 |
| `Invalid or expired token` | JWT 验签失败/过期 | 清 token → 跳登录页 |

## 4. 前端示例

```js
// 登录（与之前完全一致）
const login = async (username, password) => {
  const res = await fetch('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password }),
  });
  const body = await res.json();
  if (body.code !== 200) throw new Error(body.message);
  localStorage.setItem('token', body.data.token);
};

// 登出：先调接口，再清本地 token
const logout = async () => {
  try {
    await fetch('/api/auth/logout', {
      method: 'POST',
      headers: { Authorization: `Bearer ${localStorage.getItem('token')}` },
    });
  } finally {
    localStorage.removeItem('token');
    location.href = '/login';
  }
};

// 统一 401 处理
const request = async (url, options = {}) => {
  const res = await fetch(url, {
    ...options,
    headers: { ...options.headers, Authorization: `Bearer ${localStorage.getItem('token')}` },
  });
  const body = await res.json();
  if (body.code === 401) {
    localStorage.removeItem('token');
    location.href = '/login';
  }
  return body;
};
```

## 5. 注意事项

1. **上线需重新登录一次**：上线前签发的存量 token 在 Redis 中没有会话，会被判 401，属预期行为。
2. **允许多端同时在线**：同一账号在多个浏览器/设备登录互不影响；改密或登出会让对应用户的 token 失效（登出只失效当前 token，改密失效全部）。
3. **登出接口必须调用**：只清本地 token 不调接口时，服务端会话会保留到 2 小时后自然过期。
4. Redis 故障时后端会自动回退数据库校验，登录与访问不中断；此时服务端主动失效能力暂不可用（后端会记 WARN 日志）。