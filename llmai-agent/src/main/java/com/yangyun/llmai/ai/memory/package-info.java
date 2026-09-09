/**
 * Agent 记忆系统（滑动窗口 + 语义记忆），实现 {@code docs/LLM_Memory.md}。
 *
 * <h2>两套记忆</h2>
 * <ul>
 *   <li><b>历史记录</b>：{@link com.yangyun.llmai.ai.memory.MemoryEntry} 原始对话流水，
 *       按 {@code llm.memory-max-rounds} 取最近 N 轮塞进 prompt（滑动窗口）</li>
 *   <li><b>语义记忆</b>：{@link com.yangyun.llmai.ai.memory.SemanticMemory} 提炼后的任务状态，
 *       状态机为 {@code 开始 → 处理中/异常 → 已完成/未完成}（{@link com.yangyun.llmai.ai.memory.TaskStatus}）</li>
 * </ul>
 *
 * <h2>一轮对话里的流转</h2>
 * <pre>
 *  用户提问
 *    │  1. SemanticMemoryService.prepareForQuestion：判断本会话有没有语义记忆
 *    │     - 没有 → 建一条「开始」状态
 *    │     - 上一任务已终态 → 状态退回「开始」
 *    │  2. LlmChatClient 把「语义记忆 + 协议指令 + 最近 N 轮历史 + 本次提问」发给大模型
 *    │  3. 大模型回答末尾回带 &lt;semantic_memory&gt;{...}&lt;/semantic_memory&gt;
 *    │  4. SemanticMemoryCodec 剥掉标签 → 正文给用户，语义记忆替换存储（版本 +1）
 *    │  5. 当轮没回带 → SemanticMemorySummarizer 异步再发一次请求整理语义记忆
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
