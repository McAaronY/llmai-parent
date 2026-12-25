# 状态常量统一任务计划

## 目标
消除 Service 层散落的状态字符串常量，统一为 `statemachine` 包枚举（与现有
`ProductionOrderStatus` / `WorkCardStatus` / `OperationPlanStatus` 标杆一致：
中文 label + `of()` 解析 + 大小写不敏感）。

## 新增枚举（llmai-mes/.../mes/statemachine/）

| 枚举 | 取值 | 替代 |
|------|------|------|
| `MesEnableStatus` | ACTIVE("active") / DISABLED("disabled") | MesWorkCenterService、MesLocationService、MesDictService 的 STATUS_ACTIVE/DISABLED |
| `PickTaskStatus` | PENDING / PARTIAL / COMPLETED / CANCELLED | MesPickTaskService 的 4 个 STATUS_* |
| `NonconformStatus` | OPEN / DISPOSING / CLOSED | MesNonconformService 的 3 个 STATUS_* + MesOperationReportService 的 NONCONFORM_STATUS_* |
| `OperationReportStatus` | CONFIRMED / REVERSED | MesOperationReportService 的 STATUS_CONFIRMED/REVERSED |
| `StockStatus` | NORMAL / PENDING_QC / FROZEN / SCRAPPED | MesStockService 的 STOCK_STATUS_NORMAL（仅用到的） |

## 不动的部分（说明）
- `DISPOSITION_CONCESSION` / `DISPOSITION_SCRAP`：处置方式枚举，当前仅在注释/比较中使用，待确认是否需要枚举化——本轮先保留（不在状态常量范围）
- `TRACE_TYPE_BATCH` / `TRACE_TYPE_SN`：追溯粒度，与物料 traceType 字段同源，本轮保留
- `MAX_NONCONFORM_SIZE` 等数值常量：非状态常量，保留
- Converter 里的 `constant = "active"`：MapStruct 映射需要字符串常量，改为引用枚举 `.name()`（如 `constant = "active"` 仍可，但改为 `expression` 用枚举更规范——本轮保持 constant 字符串以免破坏已验证的 Converter，待验证后再评估）
- DTO 里的 `STATUS_PATTERN` 正则：校验用，不动

## 修改 Service（删除常量定义 + 替换引用为枚举 .name()）
- [ ] MesWorkCenterService
- [ ] MesLocationService
- [ ] MesDictService
- [ ] MesPickTaskService
- [ ] MesNonconformService
- [ ] MesOperationReportService
- [ ] MesStockService

## 验证
- [ ] `mvn clean test -pl llmai-mes -DskipITs` 全部通过
- [ ] 全历史/工作区 grep 无残留的 `STATUS_ACTIVE` 等旧常量
- [ ] 提交 git

## 状态：进行中
