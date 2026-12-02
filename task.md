# 任务记录

## 2026-07（MinIO 对象存储接入）

**需求**：系统接入本地 Docker MinIO（silo 容器，9000/9001）；要求存储层可替换（后续可能换其他对象存储）；上传需在数据库留记录。对应方案 C：

- 存储抽象：`FileStorage` 接口 + `LocalFileStorage`（默认）/ `MinioStorage`（S3 协议，换 R2/AWS S3 只改配置，换 OSS 加实现类），`storage.type=local|minio` 切换
- 图片链路：生成图 / 聊天上传图写 MinIO，`GET /api/ai/images/{fileName}` 从存储读（本地兜底存量）；图生图参考图统一走 `FileStorage`
- 上传记录：新表 `file_records`（对象 key、来源 ai_chat_upload/ai_image_generate/api_upload、上传人、桶、大小、content_type、状态 active/deleted）
- 管理 API：`/api/storage/**`（上传/下载/列表/删除/连通性检测），Swagger 独立分组 `storage`，二进制下载不套三段式

**状态**：进行中（2026-07 开始）

- [x] 需求调研与方案确认（MinIO 容器就绪、依赖选型 minio 8.5.17）
- [ ] 存储抽象层（llmai-file：接口 + 本地/MinIO 实现 + 配置 + 单测）
- [ ] 上传记录表（schema.sql + migration + Entity/Mapper）
- [ ] 管理 API（StorageController + 单测）
- [ ] 图片/聊天上传链路接入（ImageTools / AiImageController / AiRouterController）
- [ ] 全量单测 + 构建 + 容器部署 + curl 验证（含 MinIO 连通性、图片读写、上传记录落库）
- [ ] 文档（设计说明 + docs/frontend 前端需求 + README/AGENTS 索引）
- [ ] git 提交

---

# MES 模块补全任务（已暂停，等待用户确认是否继续）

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
