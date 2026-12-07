# 流程设计器 BPMN 样例

本目录存放**可直接部署**的 BPMN 2.0 样例文件，用于流程设计器联调、接口测试与培训。
每个文件都自带完整的 `<bpmndi:BPMNDiagram>` 图形信息，导入后能在画布上正常显示连线。

## 为什么需要这份样例

手写或简化生成的 BPMN 常出现两类问题，且**现象与原因不一致**，排查耗时：

| 现象 | 实际原因 |
|------|----------|
| 流程能部署、能跑通，但画布上**看不到连线** | XML 里有 `<sequenceFlow>`（语义），但缺 `<bpmndi:BPMNEdge>`（坐标）。引擎只认语义，bpmn-js 靠坐标渲染 |
| 流程部署成功，但一启动就**卡在第一个节点** | 缺 `<sequenceFlow>`。引擎找不到出线，无法推进 |

**结论**：一条连线要写两处 —— 语义的 `<sequenceFlow>` **和** 图形的 `<bpmndi:BPMNEdge>`。
只写一处时，要么看不见，要么跑不通。

## 部署前校验：不能使用的流程绝不部署

后端在部署时会用 `BpmnProcessValidator` 校验流程，以下两类**会导致并行汇聚卡死**的结构会被拒绝（`code=400`）：

1. **排他网关多条出口指向同一个并行汇聚点**：token 无法在汇聚点合并。
2. **并行分支流向普通结束事件**（非终止结束事件）：某分支 token 提前消失，汇聚点永远等不齐。

   > 正确做法：并行分支需要提前结束时，使用**终止结束事件** `<terminateEventDefinition/>`，
   > 它会终止整个流程实例，其他分支 token 一并消失，不会卡在汇聚点。

校验错误信息会明确指出问题节点和修正方法。用户在设计器里画出的流程即使未实时提示，
部署时也会被兜底拦截，不会出现"部署成功却走不到结束"的流程。

## 样例清单

| 文件 | 流程 Key | 覆盖能力 |
|------|----------|----------|
| `leaveRequest.bpmn` | `leaveRequest` | 开始 → 提交申请 → 部门审批 → 排他网关（通过/驳回）→ 结束 |
| `multiGatewayTest.bpmn` | `multiGatewayTest` | 两级审批串联 + 两个排他网关，覆盖「全通过 / 主管驳回 / 人事驳回」三条路径 |
| `complexApproval.bpmn` | `complexApproval` | 复杂多级：会签×2 + 并行3分支 + 5排他网关 + 接收任务 + 特设子流程 + 驳回终止结束 |

## 连线坐标的写法

每个 `<sequenceFlow>` 对应一个 `<bpmndi:BPMNEdge>`，`bpmnElement` 属性必须等于 `sequenceFlow` 的 `id`：

```xml
<!-- 语义：谁指向谁 -->
<sequenceFlow id="f1" sourceRef="apply" targetRef="approve"/>

<!-- 图形：画布上怎么画（bpmnElement 必须是 f1） -->
<bpmndi:BPMNEdge id="Edge_f1" bpmnElement="f1">
  <di:waypoint x="270" y="200"/>
  <di:waypoint x="330" y="200"/>
</bpmndi:BPMNEdge>
```

坐标取自节点 `<dc:Bounds>` 的边界：起点节点右边中点 → 目标节点左边中点。
`xmlns:di` 命名空间必须声明为 `http://www.omg.org/spec/DD/20100524/DI`，否则 `di:waypoint` 不生效。

## 自检方法

改完 BPMN 后，用下面两条命令确认连线没丢：

```bash
# 1. 语义与图形数量必须相等
grep -c '<sequenceFlow' x.bpmn
grep -c '<bpmndi:BPMNEdge' x.bpmn

# 2. 部署后从接口拿回 XML，再数一次（确认平台没在部署时改动）
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://127.0.0.1:8081/api/flowable/process-definitions/{definitionId}/diagram"
```

两处 `sequenceFlow` 与 `BPMNEdge` 的数量一致，且无 `bpmnElement` 对不上的边，才算完整。

## 与节点配置的关系

样例只描述**流程结构**（谁流向谁、网关条件表达式），不含办理人。
办理人由「节点配置」在运行时决定，见：

- `docs/frontend/OA_MES_Flowable_API_Requirement.md` — 节点配置、办理人范围、进度接口
- `docs/design/PROCESS_BUSINESS_BINDING.md` — 流程与业务的绑定设计

网关条件表达式用的是自定义变量名（如 `${myResult == true}`、`${res1 == true}`），
对应节点配置的 `result_variable`；未配置时用平台默认名 `approved`。

## 使用方式

通过部署接口导入：

```bash
curl -X POST http://127.0.0.1:8081/api/flowable/deploy \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d "$(python3 -c "import json;print(json.dumps({'xml':open('leaveRequest.bpmn').read(),'processKey':'leaveRequest','processName':'请假申请'}))")"
```

重复部署同一 Key 会自动升版本（v1、v2…），在跑实例仍走各自启动时的版本，不受影响。
