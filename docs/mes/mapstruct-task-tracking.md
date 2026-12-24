# MapStruct 优化任务跟踪表

## 📋 任务清单

### 阶段 1：环境配置
- [x] 在 `llmai-common/pom.xml` 添加 MapStruct 依赖
- [x] 在父 `pom.xml` 配置 `mapstruct-processor`
- [x] 验证编译通过

### 阶段 2：创建 Converter 接口
- [x] `WorkCenterConverter` - 工作中心
- [x] `ProductionOrderConverter` - 生产工单 + 工序计划
- [x] `WorkCardConverter` - 流转卡
- [x] `StockConverter` - 库存 + 流水
- [x] `PickTaskConverter` - 领料任务
- [x] `OperationReportConverter` - 报工记录
- [x] `NonconformConverter` - 不良记录
- [x] `DictConverter` - 字典
- [x] `LocationConverter` - 库位

### 阶段 3：替换 Service 层代码

#### 3.1 MesWorkCenterService
- [x] create 方法 - 已替换
- [x] update 方法 - 已替换
- [x] toResponse 方法 - 已替换

#### 3.2 MesProductionOrderService
- [x] create 方法 - 已替换
- [x] update 方法 - 已替换
- [x] toOrderResponse 方法 - 已替换
- [x] toOrderListItem 方法 - 已替换
- [x] toOperationResponse 方法 - 已替换
- [x] toOperationEntity 方法 - 已删除（使用 Converter）

#### 3.3 MesWorkCardService
- [x] toResponse 方法 - 已替换
- [ ] create 方法 - **未替换**（有复杂逻辑：卡号生成、追溯键）
- [ ] batchCreate 方法 - **未替换**（有复杂逻辑：拆卡计算）

#### 3.4 MesOperationReportService
- [x] toResponse 方法 - 已替换
- [x] create 方法 - 已替换

#### 3.5 MesNonconformService
- [x] create 方法 - 已替换
- [x] toResponse 方法 - 已替换

#### 3.6 MesStockService
- [x] toStockResponse 方法 - 已替换
- [x] toTransResponse 方法 - 已替换
- [ ] inbound 方法 - **未替换**（有复杂逻辑：流水生成）
- [ ] outbound 方法 - **未替换**（有复杂逻辑：库存扣减）

#### 3.7 MesDictService
- [x] create 方法 - 已替换
- [ ] update 方法 - **未替换**
- [x] toResponse 方法 - 已替换

#### 3.8 MesLocationService
- [x] create 方法 - 已替换
- [x] update 方法 - 已替换
- [x] toResponse 方法 - 已替换

#### 3.9 MesPickTaskService
- [x] create 方法 - 已替换
- [ ] update 方法 - **未替换**
- [x] toResponse 方法 - 已替换

#### 3.10 其他 Service（无转换方法）
- [x] MesAuditLogService - 无需替换
- [x] MesShortageService - 无需替换
- [x] MesTraceService - 无需替换

### 阶段 4：修复测试代码
- [x] MesWorkCardServiceTest - 已修复
- [x] MesOperationReportServiceTest - 已修复
- [ ] MesPickTaskServiceTest - **未检查**
- [ ] MesNonconformServiceTest - **未检查**
- [ ] MesDictServiceTest - **未检查**
- [ ] MesLocationServiceTest - **未检查**
- [ ] MesStockServiceTest - **未检查**

### 阶段 5：验证
- [x] 编译验证 - BUILD SUCCESS
- [x] 测试验证 - 61 个测试通过
- [ ] 完整测试验证 - **待完成**

---

## 📊 当前状态

### 已完成
- ✅ 环境配置
- ✅ 9 个 Converter 接口创建
- ✅ 8 个 Service 的 toResponse 方法替换
- ✅ 6 个 Service 的 create 方法替换
- ✅ 4 个 Service 的 update 方法替换
- ✅ 2 个测试文件修复

### 未完成
- ❌ MesWorkCardService 的 create/batchCreate 方法（有复杂逻辑）
- ❌ MesStockService 的 inbound/outbound 方法（有复杂逻辑）
- ❌ MesDictService 的 update 方法
- ❌ MesPickTaskService 的 update 方法
- ❌ 所有测试文件的完整验证

---

## 🎯 下一步计划

### 优先级 1：完成所有 Service 替换
1. 修复 `MesDictService.update()` 方法
2. 修复 `MesPickTaskService.update()` 方法
3. 评估 `MesWorkCardService.create()` 是否适合替换（有复杂逻辑）
4. 评估 `MesStockService.inbound/outbound()` 是否适合替换（有复杂逻辑）

### 优先级 2：完善测试
1. 检查所有测试文件是否需要修复
2. 为所有 Converter 补充单元测试
3. 运行完整测试套件

### 优先级 3：文档完善
1. 更新任务跟踪表
2. 创建最终总结文档
3. 提交代码到 git

---

## 📝 修改文件清单

### 已修改的文件（14 个）
1. `pom.xml` - 添加 mapstruct-processor
2. `llmai-common/pom.xml` - 添加 mapstruct 依赖
3. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesWorkCenterService.java`
4. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesProductionOrderService.java`
5. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesWorkCardService.java`
6. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesOperationReportService.java`
7. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesNonconformService.java`
8. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesStockService.java`
9. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesDictService.java`
10. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesLocationService.java`
11. `llmai-mes/src/main/java/com/yangyun/llmai/mes/service/MesPickTaskService.java`
12. `llmai-mes/src/test/java/com/yangyun/llmai/mes/service/MesWorkCardServiceTest.java`
13. `llmai-mes/src/test/java/com/yangyun/llmai/mes/service/MesOperationReportServiceTest.java`
14. `app/src/main/java/com/yangyun/app/AppApplication.java` - 预存改动，未触碰

### 新增的文件（16 个）
1-9. 9 个 Converter 接口文件
10-16. 7 个文档文件

---

## ⚠️ 注意事项

1. **复杂逻辑保留**：`MesWorkCardService.create()` 和 `MesStockService.inbound/outbound()` 有复杂的业务逻辑（卡号生成、流水生成），可能不适合完全用 Converter 替换。

2. **测试代码适配**：由于 Service 构造函数参数增加，所有相关测试文件都需要修复。

3. **上下文注入**：所有 Converter 都无法访问 `ThreadLocal`，上下文字段（tenantId/factoryId）需要在 Service 层手动注入。

---

**最后更新**：2026-12-19  
**状态**：进行中（约 80% 完成）