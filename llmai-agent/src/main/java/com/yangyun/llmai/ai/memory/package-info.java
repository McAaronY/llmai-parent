/**
 * Agent 记忆系统（滑动窗口 + 语义记忆），实现 {@code docs/design/LLM_Memory.md}。
 *
 * <h2>两套记忆</h2>
 * <ul>
 *   <li><b>语义记忆（默认启用）</b>：{@link com.yangyun.llmai.ai.memory.SemanticMemory}
 *       <b>整场对话的累计语义</b>：逐轮问答要点（{@link com.yangyun.llmai.ai.memory.SemanticTurn}）
 *       + 累计总结 + 任务状态，状态机为
 *       {@code 开始 → 处理中/异常 → 已完成/未完成}（{@link com.yangyun.llmai.ai.memory.TaskStatus}）。
 *       大模型只要看这一条就能知道“用户问过什么、自己答过什么”</li>
 *   <li><b>历史流水（降级用）</b>：{@link com.yangyun.llmai.ai.memory.MemoryEntry} 原始对话，
 *       语义记忆开启时只入库供接口查询，<b>不再拼进 prompt</b>；
 *       {@code llm.semantic-memory.enabled=false} 时退回旧的滑动窗口（最近 N 轮原话进 prompt）</li>
 * </ul>
 *
 * <h2>一轮对话里的流转</h2>
 * <pre>
 *  用户提问
 *    │  1. SemanticMemoryService.prepareForQuestion：本会话没有语义记忆就建一条「开始」状态，
 *    │     并把轮号推进到本轮（上一任务已终态 → 状态退回「开始」，历史照旧累计）
 *    │  2. LlmChatClient 每轮只提交三条消息：
 *    │       system    = 人设 + 技能目录 + 语义记忆协议指令
 *    │       assistant = 之前所有轮次的语义总结（用户问过什么、助手答过什么）
 *    │       user      = 本轮提问
 *    │  3. 大模型回答末尾回带 &lt;semantic_memory&gt;{...}&lt;/semantic_memory&gt;（本轮语义 + 累计总结）
 *    │  4. SemanticMemoryCodec 剥掉标签 → 正文给用户；SemanticMemory.accumulateFrom 把本轮
 *    │     <b>累加</b>进会话记忆（同一轮只保留一条逐轮要点，版本 +1）
 *    │  5. 当轮没回带 → 先按原文累加本轮要点，再由 SemanticMemorySummarizer 异步提炼同一轮
 *    │  6. 工具失败 / 超轮次 / 恢复会话失败 → 写异常记录，状态推到「异常」
 * </pre>
 *
 * <h2>存储</h2>
 * <p>记忆以 {@link com.yangyun.llmai.ai.memory.MemoryRecord} 实体存放
 * （agentName + 历史记录 + 语义记录 + 异常记录），按 {@code (sessionId, agentName)} 唯一定位；
 * 具体落在 {@link com.yangyun.llmai.ai.memory.MemoryStore} 的实现里：
 * {@link com.yangyun.llmai.ai.memory.InMemoryMemoryStore}（默认）或
 * {@link com.yangyun.llmai.ai.memory.RedisMemoryStore}（{@code llm.memory-store: redis}）。</p>
 */
package com.yangyun.llmai.ai.memory;
