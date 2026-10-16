# OA、MES 和 Flowable 接口前端开发指南

本文档提供了基于 OA、MES 和 Flowable 接口的前端开发实践指南，包括技术选型、状态管理、路由设计、通用组件等建议。

## 前置条件

- 已熟悉 Vue 3 / React 18+ 前端框架
- 已掌握 TypeScript 基础
- 了解 RESTful API 设计原则
- 熟悉前端工程化（构建、测试、部署）

## 技术栈推荐

| 层级 | 推荐技术 | 说明 |
|------|----------|------|
| 框架 | Vue 3 + TypeScript 或 React 18 + TypeScript | 推荐使用 Composition API (Vue) 或 Hooks (React) |
| 状态管理 | Pinia (Vue) 或 Redux Toolkit / Zustand (React) | 处理跨组件状态 |
| 路由 | Vue Router 4 或 React Router v6 | 前端路由管理 |
| 请求库 | Axios 或 Fetch + 拦截器 | HTTP 请求封装 |
| UI 组件 | Ant Design Vue / Element Plus 或 Ant Design / Material-UI | 丰富的企业级组件库 |
| 表单验证 | Vee-Validate / Yup (Vue) 或 React Hook Form + Yup (React) | 表单验证方案 |
| 图表 | ECharts 或 Chart.js | 数据可视化需求 |
| 代理 | Vite Proxy 或 Nginx | 开发环境跨域处理 |

## 项目结构建议

```
src/
├── api/              # API 接口层
│   ├── oa/           # OA 接口
│   │   ├── announcement.ts
│   │   ├── attendance.ts
│   │   └── leaveRequest.ts
│   ├── mes/          # MES 接口
│   │   ├── productionPlan.ts
│   │   ├── workOrder.ts
│   │   └── qualityInspection.ts
│   └── flowable/     # Flowable 接口
│       └── flowable.ts
├── components/       # 通用组件
│   ├── layout/       # 布局组件
│   ├── form/         # 表单组件
│   ├── table/        # 表格组件
│   └── modal/        # 弹框组件
├── views/            # 页面视图
│   ├── oa/           # OA 页面
│   │   ├── announcements/
│   │   ├── attendance/
│   │   └── leaveRequests/
│   ├── mes/          # MES 页面
│   │   ├── productionPlans/
│   │   ├── workOrders/
│   │   └── qualityInspections/
│   └── flowable/     # Flowable 页面
│       ├── processes/
│       └── tasks/
├── stores/           # 状态管理 (Pinia/Redux)
│   ├── oa/
│   ├── mes/
│   └── flowable/
├── utils/            # 工具函数
│   ├── request.ts    # 请求封装
│   ├── validators.ts # 表单验证规则
│   └── constants.ts  # 常量枚举
├── router/           # 路由配置
└── styles/           # 样式文件
```

## API 请求封装

建议统一封装请求方法，自动处理统一响应格式：

### Axios 封装示例 (TypeScript)

```typescript
// src/utils/request.ts
import axios from 'axios';
import { message } from 'ant-design-vue'; // 或 Element Plus 消息提示

// 创建 axios 实例
const request = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
});

// 请求拦截器
request.interceptors.request.use(
  (config) => {
    // 添加 token（如果需要鉴权）
    const token = localStorage.getItem('access_token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => Promise.reject(error)
);

// 响应拦截器
request.interceptors.response.use(
  (response) => {
    const res = response.data;
    
    // 根据统一响应格式处理
    if (res.code === 200) {
      return res.data; // 直接返回数据部分
    } else {
      // 业务错误
      message.error(res.message || '请求失败');
      return Promise.reject(new Error(res.message || '请求失败'));
    }
  },
  (error) => {
    // HTTP 错误或网络错误
    let msg = '网络错误或服务器异常';
    if (error.response) {
      msg = error.response.data?.message || `HTTP ${error.response.status}`;
    }
    message.error(msg);
    return Promise.reject(error);
  }
);

export default request;
```

### 使用示例

```typescript
// src/api/oa/announcement.ts
import request from '@/utils/request';

// 创建公告
export const createAnnouncement = (data: AnnouncementCreateRequest) => {
  return request.post('/oa/announcements', data);
};

// 获取公告列表
export const getAnnouncementList = (params: AnnouncementListParams) => {
  return request.get('/oa/announcements', { params });
};

// 更新公告
export const updateAnnouncement = (id: number, data: AnnouncementUpdateRequest) => {
  return request.put(`/oa/announcements/${id}`, data);
};

// 删除公告
export const deleteAnnouncement = (id: number) => {
  return request.delete(`/oa/announcements/${id}`);
};
```

## 状态管理建议

使用 Pinia (Vue) 或 Redux Toolkit (React) 管理跨组件状态。

### Pinia Store 示例 (Vue 3)

```typescript
// src/stores/oa/announcement.ts
import { defineStore } from 'pinia';
import { ref } from 'vue';
import { 
  getAnnouncementList, 
  createAnnouncement, 
  updateAnnouncement, 
  deleteAnnouncement,
  AnnouncementResponse,
  AnnouncementListParams
} from '@/api/oa/announcement';

export const useAnnouncementStore = defineStore('announcement', () => {
  // 状态
  const announcements = ref<AnnouncementResponse[]>([]);
  const total = ref(0);
  const loading = ref(false);
  
  // 获取列表
  const fetchList = async (params: AnnouncementListParams = {}) => {
    loading.value = true;
    try {
      const resp = await getAnnouncementList(params);
      announcements.value = resp.records || [];
      total.value = resp.total || 0;
    } finally {
      loading.value = false;
    }
  };
  
  // 创建
  const create = async (data: any) => {
    await createAnnouncement(data);
    await fetchList(); // 刷新列表
  };
  
  // 更新
  const update = async (id: number, data: any) => {
    await updateAnnouncement(id, data);
    await fetchList(); // 刷新列表
  };
  
  // 删除
  const remove = async (id: number) => {
    await deleteAnnouncement(id);
    await fetchList(); // 刷新列表
  };
  
  return {
    announcements,
    total,
    loading,
    fetchList,
    create,
    update,
    remove
  };
});
```

## 路由设计建议

采用层级路由结构，保持清晰的导航层次。

### 路由配置示例 (Vue Router 4)

```typescript
// src/router/index.ts
import { createRouter, createWebHistory } from 'vue-router';
import Layout from '@/layout/index.vue';

const routes = [
  {
    path: '/',
    component: Layout,
    redirect: '/oa/announcements',
    children: [
      // OA 模块
      {
        path: '/oa/announcements',
        name: 'OaAnnouncement',
        component: () => import('@/views/oa/announcements/ListView.vue'),
        meta: { title: '公告管理', requiresAuth: true }
      },
      {
        path: '/oa/announcements/create',
        name: 'OaAnnouncementCreate',
        component: () => import('@/views/oa/announcements/FormView.vue'),
        meta: { title: '创建公告', requiresAuth: true }
      },
      {
        path: '/oa/announcements/edit/:id',
        name: 'OaAnnouncementEdit',
        component: () => import('@/views/oa/announcements/FormView.vue'),
        meta: { title: '编辑公告', requiresAuth: true }
      },
      
      {
        path: '/oa/attendance',
        name: 'OaAttendance',
        component: () => import('@/views/oa/attendance/ListView.vue'),
        meta: { title: '考勤管理', requiresAuth: true }
      },
      // ... 考勤其他路由
      
      {
        path: '/oa/leave-requests',
        name: 'OaLeaveRequest',
        component: () => import('@/views/oa/leaveRequests/ListView.vue'),
        meta: { title: '请假管理', requiresAuth: true }
      },
      // ... 请假其他路由
      
      // MES 模块
      {
        path: '/mes/production-plans',
        name: 'MesProductionPlan',
        component: () => import('@/views/mes/productionPlans/ListView.vue'),
        meta: { title: '生产计划管理', requiresAuth: true }
      },
      // ... MES 其他路由
      
      // Flowable 模块
      {
        path: '/flowable/tasks',
        name: 'FlowableTasks',
        component: () => import('@/views/flowable/tasks/ListView.vue'),
        meta: { title: '任务管理', requiresAuth: true }
      },
      // ... Flowable 其他路由
    ]
  },
  // 登录页等不需要布局的页面
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/LoginView.vue')
  }
];

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes,
  scrollBehavior: () => ({ left: 0, top: 0 })
});

export default router;
```

## 通用组件建议

### 1. 分页组件
封装通用分页器，统一分页行为

### 2. 表格组件
配置化表格，支持排序、筛选、导出等功能

### 3. 表单组件
动态表单生成，支持验证规则自动绑定

### 4. 搜索表单
通用搜索表单，重置和提交行为统一

## 数据可视化建议

MES 模块涉及较多数据统计和分析需求：

1. **生产计划进度**：使用进度条或仪表盘展示完成率
2. **工单状态分布**：饼图或柱状图显示各状态工单数量
3. **质量检验趋势**：折线图展示合格率变化趋势
4. **设备利用率**：热力图或甘特图展示设备使用情况

推荐使用 ECharts，提供丰富的图表类型和良好的自定义能力。

## 错误处理和用户提示

1. **全局错误捕获**：在根组件捕获未处理的Promise错误
2. **表单验证**：前端实时验证 + 后端统一验证
3. **加载状态**：按钮Loading状态、页面骨架屏
4. **空状态**：列表为空时展示友好的空状态图
5. **操作确认**：删除等危险操作使用确认弹框
6. **成功提示**：操作成功后使用轻提示（Message）通知用户

## 性能优化建议

1. **按需加载**：路由懒加载，减少初始包体积
2. **防抖节流**：搜索输入、窗口resize等高频事件
3. **缓存策略**：不经常变化的数据（如字典、用户信息）适当缓存
4. **虚拟滚动**：长列表场景使用虚拟滚动优化渲染性能
5. **图片优化**：使用合适的尺寸和格式，考虑懒加载

## 国际化(i18n)准备

虽然当前需求可能是中文界面，但建议为未来国际化做准备：

1. 使用 i18n 框架（如 vue-i18n 或 react-i18n）
2. 所有硬编码文本放入语言文件
3. 时间、数字、货币等使用本地化格式化函数
4. 布局考虑左右两种方向（LTR/RTL）

## 权限控制建议

1. **路由权限**：根据用户角色控制路由访问
2. **按钮权限**：封装权限指令或权限检查函数
3. **数据权限**：后端负责数据过滤，前端仅负责展示
4. **动态菜单**：根据用户权限动态生成左侧菜单

## 测试策略

1. **单元测试**：使用 Vitest/Jest 测试工具函数和组件
2. **集成测试**：测试关键用户流程（如创建-查询-删除）
3. **端到端测试**：使用 Cypress 或 Playwright 测试完整功能
4. **Mock数据**：开发阶段使用 Mock 数据加速开发

## 构建和部署

1. **环境变量**：使用 `.env` 文件管理不同环境的配置
2. **构建优化**：生产环境开启压缩、Tree Shaking等
3. **CDN部署**：静态资源考虑使用 CDN 加速
4. **监控上线**：上线后监控错误率和性能指标

## 后续维护建议

1. **API版本控制**：考虑在URL中加入版本前缀（如 `/api/v1/`）
2. **接口文档同步**：后端API变更时及时更新前端对应接口
3. **依赖更新**：定期检查并更新项目依赖以获取安全修复
4. **代码规范**：使用 ESLint + Prettier 保持代码风格一致
5. **组件复用**：将业务无关的组件抽离到通用库

## 参考实现

参考现有的前端模块（如 AI Chat、Blog Agent 等）的实现方式：
- 查看 `docs/frontend/` 下现有的 REQUIREMENT 和 GUIDE 文档
- 参考 `src` 目录下的实际前端实现（如果存在）

> 注意：本指南提供了通用的前端架构和最佳实践，具体实现应根据项目实际情况和团队技术栈进行调整。