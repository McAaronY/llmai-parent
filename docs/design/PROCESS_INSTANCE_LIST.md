# 流程实例列表功能点

## 背景

任务管理页只显示当前待办任务，流程结束后任务消失，用户无法在界面上看到已经走完的流程，
也无法从列表进入查看历史轨迹。需要新增「流程实例」列表，展示所有发起过的流程（含已结束）。

## 功能点

### 后端

1. `GET /api/flowable/process-instances` 返回流程实例列表（历史表，含运行中与已结束），
   支持分页（page/pageSize）与按流程 key、业务 Key、状态过滤。
2. 列表项字段：实例 ID、流程定义 Key、流程名称、流程版本、业务 Key、发起人、
   开始时间、结束时间、状态（进行中/已完成/已终止）。
3. 复用 `ProcessProgressService` 的轨迹数据：点某条实例仍用已有 `GET /process-instances/{id}/progress`。

### 前端

1. Flowable 管理新增「流程实例」tab，展示上述字段的表格。
2. 支持按流程名称/业务 Key 搜索、状态筛选、分页。
3. 每行「进度」按钮打开已有的进度对话框（复用任务管理里的组件）。

## 约束

- 响应统一三段式 `code/message/data`，HTTP 200。
- 不新增依赖。
- 列表按开始时间倒序，分页上限 100 条/页。

## 落地与验证记录（2026-12-07）

- 后端：`GET /api/flowable/process-instances` 已实现（历史表分页，按开始时间倒序，支持流程 key/业务 Key 过滤）；
  `DiagramResponse` 增加 `completedActivityIds`，已结束流程的流程图能展示完整走过路径（橙色=当前节点，绿色=已走过）。
- 前端：Flowable 管理新增「流程实例」tab，显示流程名称/业务 Key/发起人/开始结束时间/状态，
  每行有「流程图」「进度」按钮；属性面板复用现有组件。
- 验证：llmai-flowable 125 个单测通过；容器实测接口返回 15 条实例（含已完成），
  流程图绿色高亮已截图存于 my-world/docs/screenshots/。
- 注意：测试镜像 `llmai-app:test` 因 Dockerfile 自引用已累积到 10GB+，本次用 docker cp 替换容器内 jar 并重启验证。
  后续应把 Dockerfile.test 的 FROM 改为干净基础镜像（本地备份 common-images.tar 内有 llmai-app:20261118-1131）。
