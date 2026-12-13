# MES 全流程流程图

> 依据此图实施。图中每个编号节点对应后续实施的一个环节。
> 灰色虚线 = ERP 范畴（未开发，暂用模拟数据）
> 实线 = MES 职责

---

## 图 1：主流程全景（端到端）

```mermaid
flowchart TD
    subgraph ERP["ERP 范畴（未开发，先用模拟数据）"]
        A1[采购申请] --> A2[采购订单]
        A2 --> A3[供应商到货]
    end

    subgraph WH1["原材料仓库"]
        B1[原材料入库<br/>mes_stock]
    end

    subgraph MASTER["基础数据"]
        M1[物料主数据<br/>mes_item]
        M2[BOM 多层<br/>mes_bom]
        M3[工作中心<br/>mes_work_center]
        M4[库位<br/>mes_location]
    end

    subgraph PLAN["生产计划"]
        C1[生产工单<br/>mes_production_order]
        C2[BOM 递归展开]
        C3{组件类型?}
        C4[领料任务<br/>mes_pick_task]
        C5[子工单<br/>半成品生产]
    end

    subgraph KIT["备料齐套"]
        D1[齐套校验]
        D2{齐套?}
        D3[领料出库<br/>mes_stock_transaction]
    end

    subgraph EXEC["生产执行"]
        E1[流转卡<br/>mes_work_card]
        E2[扫码进站]
        E3[工序报工<br/>mes_operation_report]
        E4[反冲扣料]
        E5[扫码出站]
    end

    subgraph QC["质量处置"]
        F1{有不良?}
        F2[不良记录<br/>mes_nonconform]
        F3[处置审批]
    end

    subgraph WH2["成品/半成品仓库"]
        G1[半成品入库]
        G2[成品入库]
    end

    subgraph TRACE["追溯"]
        H1[追溯关系<br/>mes_trace_relation]
        H2[跨层级追溯查询]
    end

    A3 -.->|模拟录入| B1
    M1 --> C1
    M2 --> C2
    C1 --> C2
    C2 --> C3
    C3 -->|原材料| C4
    C3 -->|半成品| C5
    C5 -.->|递归展开自身 BOM| C2
    C4 --> D1
    C5 --> D1
    D1 --> D2
    D2 -->|否,等待| D1
    D2 -->|是| D3
    D3 --> E1
    B1 -.->|扣减| D3
    E1 --> E2 --> E3 --> E4 --> E5
    E4 -.->|扣减| B1
    E3 --> F1
    F1 -->|否| E5
    F1 -->|是| F2 --> F3
    F3 --> E5
    E5 --> G2
    C5 -->|完工| G1
    G1 -.->|供上层领用| D3
    G2 --> H1
    E3 --> H1
    D3 --> H1
    H1 --> H2

    style ERP fill:#f0f0f0,stroke:#999,stroke-dasharray: 5 5
    style M2 fill:#ffe4b5
    style C2 fill:#ffe4b5
    style G2 fill:#ffe4b5
    style G1 fill:#ffe4b5
```

**橙色 = 本期要新建的部分**

---

## 图 2：多层 BOM 递归展开（核心算法）

```mermaid
flowchart TD
    S[开始: 工单 成品A 数量N] --> L1[查 A 的 ACTIVE 版本 BOM]
    L1 --> L2[取 BOM 明细行]
    L2 --> L3{还有未处理行?}
    L3 -->|否| L9[展开完成<br/>写入 mes_order_requirement]
    L3 -->|是| L4[取组件 C, 单件用量 q]
    L4 --> L5[总需求 = q × N × 1+损耗率]
    L5 --> L6{C 是什么类型?}
    L6 -->|原材料 RAW/AUXILIARY| L7[记为 MATERIAL 需求]
    L6 -->|半成品 SEMI| L8[记为 SEMI_FINISHED 需求<br/>递归: 以 C 为成品, 该数量为 N]
    L6 -->|层级超上限 或 循环引用| L10[报错终止]
    L7 --> L3
    L8 --> L3
    L9 --> END[结束]

    style L10 fill:#ffcccc
    style L8 fill:#ffe4b5
```

---

## 图 3：多层工单协同（半成品自生产）

```mermaid
flowchart TD
    O1["顶层工单<br/>生产成品A × 100"] --> X1[BOM 展开]
    X1 --> R1[需要: 原材料 R1 × 400]
    X1 --> R2[需要: 半成品 B × 100]

    R2 --> S1[自动生成子工单<br/>生产 B × 100]
    S1 --> X2[子工单 BOM 展开]
    X2 --> R3[需要: 原材料 R2 × 300]
    X2 --> R4[需要: 原材料 R3 × 200]

    R1 --> K1[生成领料任务]
    R3 --> K2[生成领料任务]
    R4 --> K3[生成领料任务]

    K2 --> P1["子工单 B 生产"]
    K3 --> P1
    P1 --> W1[半成品 B 入库 × 100]

    W1 -.->|满足上层需求| Q1{顶层工单齐套?}
    K1 --> Q1
    Q1 -->|半成品未入库: 不可开工| Q2[等待]
    Q1 -->|全部满足: 可开工| P2["顶层工单 A 生产"]
    P2 --> W2[成品 A 入库 × 100]

    style W1 fill:#ffe4b5
    style W2 fill:#ffe4b5
    style Q2 fill:#ffcccc
```

---

## 图 4：分层齐套判定

```mermaid
flowchart TD
    A[齐套校验请求] --> B{检查层级}
    B -->|本工单层级| C[原材料领料是否齐]
    B -->|下层依赖| D{所有子工单<br/>已完工且半成品已入库?}
    C --> E{齐?}
    D --> F{齐?}
    E -->|否| G[缺料清单: 显示缺口]
    F -->|否| H[未满足: 显示子工单进度]
    E -->|是| I{本层通过}
    F -->|是| J{依赖通过}
    I --> K{整体齐套?}
    J --> K
    K -->|是| L[允许开工]
    K -->|否| M[禁止开工]

    style L fill:#ccffcc
    style M fill:#ffcccc
```

---

## 图 5：数据流（数据从哪来、变成什么、流向哪）

```mermaid
flowchart LR
    subgraph 人工录入
        U1[物料主数据]
        U2[BOM 结构]
        U3[原材料入库数量]
    end

    subgraph 系统计算
        S1[BOM 递归展开<br/>算出总需求]
        S2[齐套差额<br/>需求-已领]
        S3[扣料明细<br/>按 BOM 推导]
        S4[完工数量]
    end

    subgraph 存储
        T1[mes_order_requirement]
        T2[mes_pick_task]
        T3[mes_stock]
        T4[mes_stock_transaction]
        T5[mes_trace_relation]
    end

    U1 --> S1
    U2 --> S1
    S1 --> T1
    T1 --> T2
    U3 --> T3
    T2 --> S2
    S2 -->|缺口提示| UI1[用户补领料]
    UI1 --> T2
    T2 --> T4
    T4 -->|扣减| T3
    S3 --> T4
    S4 --> T3
    T3 --> T5

    style S1 fill:#ffe4b5
    style S3 fill:#ffe4b5
```

**关键点**：橙色三个框是「现在靠人、将来由系统算」的部分。

---

## 图 6：实施顺序（按流程图节点）

```mermaid
flowchart LR
    P1["第1步<br/>BOM 表 + 递归展开"] --> P2["第2步<br/>成品/半成品入库"]
    P2 --> P3["第3步<br/>工单自动展开<br/>领料/子工单"]
    P3 --> P4["第4步<br/>多层协同<br/>分层齐套"]
    P4 --> P5["第5步<br/>扣料自动化<br/>跨层级追溯"]
    P5 --> P6["第6步<br/>质量处置分支"]

    style P1 fill:#ccffcc
```

---

## 节点清单（供你后续标注细节）

| 编号 | 节点 | 现状 | 图 |
|------|------|------|-----|
| N1 | 采购申请 | ERP，未做 | 图1 |
| N2 | 原材料入库 | ✅ 有接口 | 图1 |
| N3 | 物料主数据 | ✅ 有 | 图1 |
| N4 | **BOM 多层** | ❌ 无 | 图1/2 |
| N5 | **BOM 递归展开** | ❌ 无 | 图2 |
| N6 | 生产工单 | ✅ 有 | 图1 |
| N7 | **工单需求展开** | ❌ 无 | 图3 |
| N8 | 领料任务 | ⚠️ 有，需求量靠人填 | 图1/3 |
| N9 | **子工单（半成品）** | ❌ 无 | 图3 |
| N10 | 齐套校验 | ⚠️ 假信号 | 图4 |
| N11 | **分层齐套判定** | ❌ 无 | 图4 |
| N12 | 领料出库 | ✅ 有 | 图1 |
| N13 | 流转卡 | ✅ 有 | 图1 |
| N14 | 扫码进出站 | ✅ 有 | 图1 |
| N15 | 工序报工 | ✅ 有 | 图1 |
| N16 | **反冲扣料自动推导** | ❌ 靠手填 | 图5 |
| N17 | 不良记录 | ✅ 有 | 图1 |
| N18 | 处置审批 | ✅ 有 | 图1 |
| N19 | **返工工单** | ❌ 无 | 待细化 |
| N20 | **让步接收库存标记** | ❌ 无 | 待细化 |
| N21 | **报废库存扣减** | ❌ 无 | 待细化 |
| N22 | **成品入库** | ❌ 无 | 图1/3 |
| N23 | **半成品入库** | ❌ 无 | 图1/3 |
| N24 | 批次/序列号追溯 | ✅ 单层 | 图1 |
| N25 | **跨层级追溯** | ❌ 无 | 图1 |
| N26 | 库位三类区分 | ❌ 无 | 图1 |