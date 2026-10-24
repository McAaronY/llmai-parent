package com.yangyun.llmai.ai.hook;

import java.util.Set;

/**
 * Agent Hook 接口
 * <p>
 * 实现类需为无状态、线程安全。所有方法默认空实现，按需重写。
 * <p>
 * 执行顺序：按 {@link #getOrder()} 升序执行（数值越小越先执行）。
 * <p>
 * 异常处理：Hook 内抛出的异常会被 HookRegistry 捕获并记录错误日志，
 * 不会阻塞主流程（除非是关键 Hook 且配置了 fail-fast）。
 */
public interface AgentHook {

    /**
     * Hook 唯一名称
     */
    String getName();

    /**
     * 关注的切入点集合
     */
    Set<HookPoint> getHookPoints();

    /**
     * 执行顺序，数值越小越优先
     *
     * @return 顺序值，默认 0
     */
    default int getOrder() {
        return 0;
    }

    // ===== 默认空实现 =====

    /** LLM 请求前 */
    default void preLlmCall(HookContext ctx) {
    }

    /** LLM 响应后 */
    default void postLlmCall(HookContext ctx) {
    }

    /** 工具执行前 */
    default void preToolUse(HookContext ctx) {
    }

    /** 工具执行后 */
    default void postToolUse(HookContext ctx) {
    }

    /** 发生异常 */
    default void onError(HookContext ctx, Exception e) {
    }

    /** Agent 开始 */
    default void onAgentStart(HookContext ctx) {
    }

    /** Agent 结束 */
    default void onAgentEnd(HookContext ctx) {
    }
}