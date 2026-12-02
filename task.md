# MES 模块补全任务

## 任务目标
根据 `docs/modules/llmai-mes.md` 补全接口和数据字段，实现从基础 CRUD 到完整生产流程的闭环。

## 进度追踪
- [ ] 阶段 1：基础漏洞修复
    - [ ] 创建记录时自动填充 `planner_id` / `inspector_id`
    - [ ] 强化 `PUT` 接口的状态机校验
- [ ] 阶段 2：报工流水功能实现
    - [ ] 创建 `mes_work_order_reports` 表
    - [ ] 实现 `POST /api/mes/work-orders/{id}/reports` (报工并累加工单数量)
    - [ ] 实现 `GET /api/mes/work-orders/{id}/reports`
- [ ] 阶段 3：异常上报功能实现
    - [ ] 创建 `mes_work_order_exceptions` 表
    - [ ] 实现 `POST /api/mes/work-orders/{id}/exceptions` (上报并暂停工单)
    - [ ] 实现 `GET /api/mes/work-orders/{id}/exceptions`
- [ ] 阶段 4：完工审核与返工流程
    - [ ] 调整工单状态机：`in_progress` -> `pending_review` -> `completed`
    - [ ] 实现 `POST /api/mes/work-orders/{id}/review`
    - [ ] 实现 `POST /api/mes/work-orders/{id}/rework` (状态回退及轮次记录)
- [ ] 阶段 5：自检与验证
    - [ ] 补全单元测试
    - [ ] 验证接口三段式响应
