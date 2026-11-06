#### LLM 记忆系统设计

1. 常见办法 
   1. 滑动窗口
   2. 滑动窗口+语义记忆


### 优化记忆系统
1. 增加语义记忆系统,每一次点用大模型之后需要,再次调用大模型对当前会话总结道语义记忆中需要
   1. 语义记忆中需要有当前任务的状态,状态分别是[开始-->处理中/异常--->已完成/未完成]
   2. 语义记忆需要对用户的提问和LLM的回复做语义提取,在保证上下文的连贯性中,保证语义的一致性

### 开发需求
1. 在原有的记忆系统中增加语义记忆
2. 用户提交问题的时候,应该先判断系统是否存在语义记忆,存在提交语义记忆和用户需求给LLM
3. 每一次提交过去需要然LLM返回当前的语义记忆,包含用户的和LLM自身的回复
4. 如果LLM不能在当轮会话中进行总结语义记忆,需要通过异步的方式,在LLM返回结果后,再次对LLM 发起请求要求它整理语义记忆
5. 语义记忆需要和sessionI的进行关联,更好的追踪

### 需要修改的地方
llmai-agent 模块
1. **package com.yangyun.llmai.ai.memory;** 包下增加语义记忆
2. 可以需要 memoryStore 需要通过实体记录,里面的字段后 agent的名称,对于的历史记录,语义记录,异常记录

### 流程图如下
```mermaid
  graph TB
   a[用户]-->|1:提问|b[LLM]
   b-->|回答|a
   b-->|2:再次提问|a
   b-->|生成|c[语义记录]
   a-->|3:提问|c-->|带上语义记录提交给|b
   b-->|返回当前语义记忆替换|c
```

---

## 实现落地（llmai-agent / com.yangyun.llmai.ai.memory）

### 开发需求 → 代码对应

| 需求 | 实现 |
|------|------|
| 1. 原有记忆系统增加语义记忆 | `SemanticMemory`（任务/状态/**逐轮问答要点 turns**/累计总结/事实/待办/异常）+ `MemoryRecord` 实体；历史流水 `MemoryEntry` 保留但只做接口查询 |
| 2. 提问前先判断是否已有语义记忆，存在则「语义记忆 + 用户需求」一起提交 | `SemanticMemoryService.prepareForQuestion()`（推进轮号）→ `LlmChatClient.buildMessageList()` 拼三条消息：`system`(人设+技能+协议指令) / `assistant`(整场对话语义，`SemanticMemoryCodec.renderHistoryMessage`) / `user`(本轮提问) |
| 3. 每次提交要让 LLM 返回当前语义记忆并累加 | 协议指令要求模型在回复末尾回带 `<semantic_memory>{...}</semantic_memory>`；`SemanticMemoryCodec.parseReply()` 剥标签 + `AgentMemoryService.saveSemantic()` → `MemoryRecord.mergeSemantic()` → `SemanticMemory.accumulateFrom()` **累计**（version 自增，同一轮只留一条要点） |
| 4. 模型当轮没总结 → 异步再次请求整理 | 先 `SemanticMemoryService.recordFallbackRound()` 按原文落一条本轮要点（保证下一轮一定看得见），再由 `SemanticMemorySummarizer`（独立线程池 `semantic-memory-summarizer`）二次调用大模型提炼同一轮，来源标记 `MODEL_ASYNC` |
| 5. 语义记忆与 sessionId 关联 | 记忆主键为 `(sessionId, agentName)`；`/ai/chat?sessionId=` 传入，响应 `memorySessionId` 回传；`ConversationSession.memorySessionId` 让 FRONTEND 工具暂停→恢复也落在同一会话 |
| 状态[开始→处理中/异常→已完成/未完成] | `TaskStatus` 枚举 + `canMoveTo()` 流转校验，非法状态词容错解析（中英文） |
| memoryStore 用实体记录（agent 名、历史、语义、异常） | `MemoryRecord{agentName, sessionId, history[], semantic(turns[]+summary), exceptions[]}`，存储抽象 `MemoryStore` |

---

## 修订记录

### 2025-10：语义记忆从「最后一次总结」改为「整场对话累计」

**问题（用户反馈）**：原实现的语义记忆是**整条替换**的 —— 每轮大模型回带的 `userIntent`/`assistantSummary`
只描述本轮，写回时把上一版覆盖掉，于是大模型只记得上一次问答，前几轮的信息全靠
「滑动窗口原话」这条条消息撑着；一旦窗口超出 `memory-max-rounds`，早期的用户提问和模型回答就彻底丢了。

**修改后的行为**：

1. 语义记忆变成**会话级累计**实体：
   - `turns`（`SemanticTurn` 列表）—— 每一次「用户问了什么 + 助手答了什么」留一条，按轮号归位；
   - `summary` —— 整场对话的累计总结（模型写；模型没写时后端把 turns 串成一段）；
   - `facts` —— 跨轮去重累计的关键事实。
2. **累计动作在后端做**（`SemanticMemory.accumulateFrom`），不依赖模型自觉，模型只需要写本轮：
   - 同一 `round` 只保留一条要点 → 异步补写是「提炼」而不是「再加一遍」；
   - 模型没按协议回带、异步也关掉时，`recordFallbackRound` 按原文先落库，历史不会断；
   - 轮号 `round` 由 `MemoryRecord.beginRound()` 在提问时递增（上一轮已记下要点才 +1），
     所以「重复写同一轮」不会把历史翻倍。
3. **提交给大模型的消息固定三条**（原来会有 5~2N 条）：

   | 顺序 | role | 内容 |
   |------|------|------|
   | 1 | `system` | Agent 人设 + 技能目录 + 语义记忆协议指令（合并成一条） |
   | 2 | `assistant` | 本会话到目前为止的**全部**对话语义：累计总结 + 逐轮「用户：…／助手：…」+ 已确认事实 + 任务状态 |
   | 3 | `user` | 用户本轮的提问 |

   首轮还没有历史，所以只有 `system` + `user` 两条；工具调用循环中按 function calling 协议追加的
   `assistant`/`tool` 消息不受此限。
4. 原始历史流水（`MemoryEntry`）仍然入库，但**不再进 prompt**；
   需要旧行为时把 `llm.semantic-memory.enabled` 设为 `false` 即可退回滑动窗口。

**指导文档 / 测试**：
- 单元测试 `llmai-agent/src/test/java/com/yangyun/llmai/ai/memory/SemanticMemoryAccumulateTest.java`（累计、同一轮覆盖、超上限丢最旧、原文兜底）
- 端到端 `SemanticMemoryConversationTest.java`（用 StubLlmHttpClient 捕获真实请求体，断言「只有三条消息」且 assistant 里含前几轮全部语义）
- 运行：`mvn -pl llmai-agent test -Dtest='SemanticMemory*Test'`

### 存储实现

| 配置 `llm.memory-store` | 实现 | 说明 |
|------------------------|------|------|
| `memory`（默认） | `InMemoryMemoryStore` | 进程内 ConcurrentHashMap，单实例开发环境 |
| `redis` | `RedisMemoryStore` | key `llmai:memory:record:<sessionId>|<agentName>`，TTL 由 `llm.memory-ttl-seconds` 控制（默认 7 天） |

### 关键配置

```yaml
llm:
  memory-enabled: true          # 记忆总开关（Agent 级 memory-enabled 可覆盖）
  memory-max-rounds: 10         # 滑动窗口保留轮数（仅语义记忆关闭时影响 prompt）
  memory-store: memory          # memory / redis
  memory-ttl-seconds: 604800    # 仅 redis 生效
  semantic-memory:
    enabled: true               # false = 退化为纯滑动窗口记忆
    async-enabled: true         # 需求4 的异步提炼
    max-facts: 8                # 单轮列表（待办等）最多几条
    max-chars: 400              # 单字段最多多少字
    max-summary-chars: 2000     # 累计总结（整场对话）最多多少字
    max-turns: 20               # 逐轮问答要点最多累计几轮（超出丢最旧）
    max-history-facts: 30       # 累计关键事实最多保留几条
    max-history-chars: 4000     # 提交给大模型的历史语义消息最多多少字
    async-config-key: ""        # 异步总结用专用模型配置键；留空 = 沿用本轮 Agent 模型
```

### 查询接口（Swagger 分组「AI 记忆」，`app` 的 `MemoryController`）

| 方法 | 路径 | 用途 |
|------|------|------|
| GET | `/memory/{agentKey}` | Agent 历史流水（跨会话聚合） |
| DELETE | `/memory/{agentKey}` | 清除该 Agent 全部记忆 |
| GET | `/memory/session/{sessionId}` | 会话完整记忆：历史 + 语义 + 异常 |
| GET | `/memory/session/{sessionId}/semantic` | 只看语义记忆（累计总结、**逐轮问答要点 turns**、任务状态、版本、轮次） |
| DELETE | `/memory/session/{sessionId}` | 清除整个会话记忆 |
| GET | `/memory/sessions` | 全部记忆总览 + 还在排队的异步补写任务数 |
