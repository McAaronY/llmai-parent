# MES / ERP 前端缺陷台账

> 记录开发过程中发现并修复的前端缺陷，含根因与预防措施。
> 目的：同类问题不再重复出现。
> **最后更新**：2026-12-15

## 一、缺陷清单

### 缺陷 1：工单下钻跳转缺 locale 前缀 → 404

- **提交**：`76de4c6`
- **现象**：点工单行的「流转卡」「工序报工」「不良明细」按钮，跳转 404
- **根因**：`MesDrillDownProvider.drillToOrder` 直接用 `router.push(href)`，`href` 形如 `/mes/work-cards`，但路由在 `src/app/[locale]/mes/...` 动态段下，缺 locale 前缀匹配不到页面
- **修复**：拼接 locale 前缀
- **影响范围**：三个下钻按钮

### 缺陷 2：流转卡追溯跳转缺 locale 前缀

- **提交**：`8252187`
- **现象**：流转卡行内「追溯」按钮跳转失败
- **根因**：`work-card-view.tsx` 硬编码 `router.push('/mes/trace?...')`
- **修复**：改用项目已有的 `withLocale` 工具函数；`WorkCardView` 新增 `locale` prop 由路由页传入

### 缺陷 3：流转卡每行出现两个「追溯」按钮

- **提交**：`5a62bb5`
- **现象**：操作列显示「追溯 追溯 冻结 报废」
- **根因**：`CARD_ACTION_KEYS` 里除冻结态都含 `'trace'`，与视图单独渲染的追溯按钮重复；且 actions 分支里**没有 trace 的处理逻辑**，第二个按钮点了没反应（死按钮）
- **修复**：从 `CARD_ACTION_KEYS` 移除 `'trace'`
- **教训**：动作键与专门的渲染逻辑重复，会导致「有按钮但没功能」

### 缺陷 4：locale 前缀重复拼接 `/zh/zh/`

- **提交**：`5a62bb5`（与缺陷 3 一起修）
- **现象**：`/zh/zh/mes/work-cards?...`
- **根因**：缺陷 1 的修复用 `pathname` 推导前缀，但调用方传的 `href` 有的已含 locale（`DRILL_TARGETS` 注释说「不含」，测试传的是含的）
- **修复**：改用 `withLocale`——它内部判断「已带前缀则原样返回」，两种写法都兼容
- **教训**：**修复引入的 bug 被单元测试抓到**。这说明测试是有效的，不能因为「只是小修」就跳过测试

### 缺陷 5：采购入库页渲染期 setState

- **提交**：`5ddf535`
- **现象**：控制台报 `Cannot update a component (GlobalLoading) while rendering a different component (ErpReceiptView)`
- **根因**：`useErpSupplierOptions` 把 `useState` 的**惰性初始化器**当成「挂载时执行一次」的钩子：
  ```js
  useState(() => { void load(); });   // ← 误用
  ```
  `useState` 初始化函数在**渲染期间**执行，`load()` 里 `setLoading(true)` → `apiFetch` → `startLoading()` → 通知 `GlobalLoading` 更新，而此时 `ErpReceiptView` 正在渲染
- **修复**：改用 `useEffect` + `ignore` 标志防竞态，与项目既有 `useDictOptions` 模式一致
- **教训**：`useState(fn)` 的 `fn` 是初始化器不是生命周期钩子

### 缺陷 6：追溯页无参数访问崩溃

- **提交**：`4a90fff`
- **现象**：`Cannot read properties of undefined (reading 'toLowerCase')`
- **根因**：**对象展开覆盖默认值的陷阱**。`initialForm` 写成：
  ```js
  { direction: cond ? v : undefined }   // URL 无参数时，键存在但值 undefined
  ```
  合并时 `{ ...INITIAL_TRACE_FORM, ...initialForm }` 按 key 覆盖——**key 存在但值为 undefined 也算覆盖**，把默认的 `'BACKWARD'` 顶掉
- **为什么没早发现**：从流转卡跳转过去带了 `direction=BACKWARD` 所以正常；只有**直接输 URL 进页面**才崩
- **修复**：只往 `initialForm` 里放真实有值的字段
- **教训**：构造「覆盖默认值」的对象时，不能用 `undefined` 占位

## 二、共性规律

**六个缺陷全是「首次加载 / 首次访问就崩或行为不对」**：

| 触发方式 | 缺陷编号 |
|---|---|
| 点击按钮跳转 | 1、2、3 |
| 直接访问页面 URL | 6 |
| 页面首次渲染 | 5 |

**根本原因**：之前的验证主要靠**点击流程**（登录 → 进列表 → 点按钮），漏了两类路径：
1. **直接输 URL 进页面**（绕过跳转链路）
2. **URL 不带参数进页面**（依赖跳转带参）

## 三、未覆盖的验证盲区

以下路径**尚未系统验证**，很可能还有同类问题：

| 盲区 | 说明 |
|---|---|
| 所有 MES 页面的裸 URL 访问 | `/zh/mes/*` 共 10 个页面 |
| 所有 ERP 页面的裸 URL 访问 | `/zh/erp/*` 共 6 个页面 |
| 英文版页面 | 只验证过中文，`/en/*` 未系统测过 |
| 英文页面残留中文 | 已知「智能助手」面板与语言切换器有中文残留 |
| 深链接 / 刷新 | 带 query 参数刷新页面是否正常 |

## 四、建议的验证清单

若要系统扫一遍，每个页面需验证：

- [ ] 无参数直接访问不崩溃
- [ ] 带参数访问正常
- [ ] 控制台零报错（排除 401 等已知噪音）
- [ ] 中文无乱码
- [ ] 英文版页面正常
- [ ] 页面内所有按钮点击有响应（无死按钮）
- [ ] 跳转链路带 locale 前缀

**实现方式**：Playwright 脚本遍历 `mes-nav.ts` / `erp-nav.ts` 里的所有路由，逐页访问并收集 `pageerror` 与 `console.error`。

## 五、相关文档

- `work-center-line-modeling.md` —— 工作中心建模问题
- `process-flowchart.md` —— 全流程与进度标记
- `data-flow-gaps.md` —— 一期数据流断点