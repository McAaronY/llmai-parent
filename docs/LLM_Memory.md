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
| 1. 原有记忆系统增加语义记忆 | `SemanticMemory`（任务/状态/用户意图/助手回复/摘要/事实/待办/异常）+ `MemoryRecord` 实体；历史流水仍走 `MemoryEntry` 滑动窗口 |
| 2. 提问前先判断是否已有语义记忆，存在则「语义记忆 + 用户需求」一起提交 | `SemanticMemoryService.prepareForQuestion()` → `LlmChatClient.buildMessageList()` 插入 system 消息（见 `SemanticMemoryCodec.renderPrompt`） |
| 3. 每次提交要让 LLM 返回当前语义记忆并替换 | 协议指令要求模型在回复末尾回带 `<semantic_memory>{...}</semantic_memory>`；`SemanticMemoryCodec.parseReply()` 剥标签 + `AgentMemoryService.saveSemantic()` 替换（version/round 自增） |
| 4. 模型当轮没总结 → 异步再次请求整理 | `SemanticMemorySummarizer`（独立线程池 `semantic-memory-summarizer`，二次调用大模型，来源标记 `MODEL_ASYNC`） |
| 5. 语义记忆与 sessionId 关联 | 记忆主键为 `(sessionId, agentName)`；`/ai/chat?sessionId=` 传入，响应 `memorySessionId` 回传；`ConversationSession.memorySessionId` 让 FRONTEND 工具暂停→恢复也落在同一会话 |
| 状态[开始→处理中/异常→已完成/未完成] | `TaskStatus` 枚举 + `canMoveTo()` 流转校验，非法状态词容错解析（中英文） |
| memoryStore 用实体记录（agent 名、历史、语义、异常） | `MemoryRecord{agentName, sessionId, history[], semantic, exceptions[]}`，存储抽象 `MemoryStore` |

### 存储实现

| 配置 `llm.memory-store` | 实现 | 说明 |
|------------------------|------|------|
| `memory`（默认） | `InMemoryMemoryStore` | 进程内 ConcurrentHashMap，单实例开发环境 |
| `redis` | `RedisMemoryStore` | key `llmai:memory:record:<sessionId>|<agentName>`，TTL 由 `llm.memory-ttl-seconds` 控制（默认 7 天） |

### 关键配置

```yaml
llm:
  memory-enabled: true          # 记忆总开关（Agent 级 memory-enabled 可覆盖）
  memory-max-rounds: 10         # 滑动窗口保留轮数
  memory-store: memory          # memory / redis
  memory-ttl-seconds: 604800    # 仅 redis 生效
  semantic-memory:
    enabled: true               # false = 退化为纯滑动窗口记忆
    async-enabled: true         # 需求4 的异步补写
    max-facts: 8
    max-chars: 400
    async-config-key: ""        # 异步总结用专用模型配置键；留空 = 沿用本轮 Agent 模型
```

### 查询接口（Swagger 分组「AI 记忆」，`app` 的 `MemoryController`）

| 方法 | 路径 | 用途 |
|------|------|------|
| GET | `/memory/{agentKey}` | Agent 历史流水（跨会话聚合） |
| DELETE | `/memory/{agentKey}` | 清除该 Agent 全部记忆 |
| GET | `/memory/session/{sessionId}` | 会话完整记忆：历史 + 语义 + 异常 |
| GET | `/memory/session/{sessionId}/semantic` | 只看语义记忆（含任务状态、版本、轮次） |
| DELETE | `/memory/session/{sessionId}` | 清除整个会话记忆 |
| GET | `/memory/sessions` | 全部记忆总览 + 还在排队的异步补写任务数 |
