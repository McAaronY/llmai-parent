package com.yangyun.llmai.ai.memory;

import java.util.List;
import java.util.function.Consumer;

/**
 * 记忆存储抽象：{@link MemoryRecord} 实体的读写口子。
 *
 * <p>记忆的业务语义（历史流水 / 语义记录 / 异常记录）全部收敛在实体里，
 * 存储只负责「放在哪、怎么原子改、怎么清」。换实现不影响上层服务。</p>
 *
 * <p>现有实现：</p>
 * <ul>
 *   <li>{@link InMemoryMemoryStore} —— 进程内 ConcurrentHashMap（默认，单实例开发环境）</li>
 *   <li>{@link RedisMemoryStore} —— Redis 持久化（多实例共享 / 重启不丢），
 *       配置 {@code llm.memory-store: redis} 开启</li>
 * </ul>
 */
public interface MemoryStore {

    /** 读一条记录；不存在返回 null。返回的是副本，改它不会影响存储 */
    MemoryRecord find(String sessionId, String agentName);

    /** 读某个会话下所有 Agent 的记录（需求5：按 sessionId 追踪整条链路） */
    List<MemoryRecord> findBySession(String sessionId);

    /** 读全部记录（运维 / 调试用） */
    List<MemoryRecord> findAll();

    /**
     * 原子更新：记录不存在时先新建，再把实体交给 mutator 修改后写回。
     *
     * @param mutator 直接改传入的 {@link MemoryRecord}（appendHistory / mergeSemantic / beginRound / recordException）
     */
    void update(String sessionId, String agentName, Consumer<MemoryRecord> mutator);

    /** 删除某个 Agent 的全部记忆，返回删除条数 */
    int deleteByAgent(String agentName);

    /** 删除某个会话的全部记忆（含所有 Agent），返回删除条数 */
    int deleteSession(String sessionId);

    /** 实现名，日志用 */
    String name();
}
