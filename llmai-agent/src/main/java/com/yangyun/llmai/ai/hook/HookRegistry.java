package com.yangyun.llmai.ai.hook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hook 注册中心
 * <p>
 * 管理所有 {@link AgentHook} 实例，按切入点分组、按顺序排序。
 * 提供统一的火点触发方法，异常隔离不阻塞主流程。
 */
@Component
public class HookRegistry {

    private static final Logger log = LoggerFactory.getLogger(HookRegistry.class);

    /** 所有注册的 Hook，按顺序排序 */
    private final List<AgentHook> hooks = new CopyOnWriteArrayList<>();

    /** 按切入点分组的 Hook 索引，键为 HookPoint，值为有序 Hook 列表 */
    private final Map<HookPoint, List<AgentHook>> hooksByPoint = new ConcurrentHashMap<>();

    /**
     * 注册 Hook
     *
     * @param hook Hook 实例
     */
    public void register(AgentHook hook) {
        if (hook == null) return;
        // 同名替换
        hooks.removeIf(h -> h.getName().equals(hook.getName()));
        hooks.add(hook);
        rebuildIndex();
        log.info("➕ 注册 Hook: {} (order={}, points={})", hook.getName(), hook.getOrder(), hook.getHookPoints());
    }

    /**
     * 注销 Hook
     *
     * @param hookName Hook 名称
     * @return 是否成功注销
     */
    public boolean unregister(String hookName) {
        boolean removed = hooks.removeIf(h -> h.getName().equals(hookName));
        if (removed) {
            rebuildIndex();
            log.info("➖ 注销 Hook: {}", hookName);
        }
        return removed;
    }

    /**
     * 获取所有 Hook（按顺序）
     */
    public List<AgentHook> getAllHooks() {
        return List.copyOf(hooks);
    }

    // ===== 火点触发方法 =====

    /** 触发 PRE_LLM_CALL */
    public void firePreLlmCall(HookContext ctx) {
        fireHooks(HookPoint.PRE_LLM_CALL, ctx, "preLlmCall");
    }

    /** 触发 POST_LLM_CALL */
    public void firePostLlmCall(HookContext ctx) {
        fireHooks(HookPoint.POST_LLM_CALL, ctx, "postLlmCall");
    }

    /** 触发 PRE_TOOL_USE */
    public void firePreToolUse(HookContext ctx) {
        fireHooks(HookPoint.PRE_TOOL_USE, ctx, "preToolUse");
    }

    /** 触发 POST_TOOL_USE */
    public void firePostToolUse(HookContext ctx) {
        fireHooks(HookPoint.POST_TOOL_USE, ctx, "postToolUse");
    }

    /** 触发 ON_ERROR */
    public void fireOnError(HookContext ctx, Exception e) {
        ctx.setException(e);
        fireHooks(HookPoint.ON_ERROR, ctx, "onError", e);
    }

    /** 触发 ON_AGENT_START */
    public void fireOnAgentStart(HookContext ctx) {
        fireHooks(HookPoint.ON_AGENT_START, ctx, "onAgentStart");
    }

    /** 触发 ON_AGENT_END */
    public void fireOnAgentEnd(HookContext ctx) {
        fireHooks(HookPoint.ON_AGENT_END, ctx, "onAgentEnd");
    }

    // ===== 内部实现 =====

    private void rebuildIndex() {
        Map<HookPoint, List<AgentHook>> newIndex = new ConcurrentHashMap<>();
        for (HookPoint point : HookPoint.values()) {
            List<AgentHook> matched = new ArrayList<>();
            for (AgentHook hook : hooks) {
                if (hook.getHookPoints().contains(point)) {
                    matched.add(hook);
                }
            }
            matched.sort(Comparator.comparingInt(AgentHook::getOrder));
            newIndex.put(point, List.copyOf(matched));
        }
        hooksByPoint.clear();
        hooksByPoint.putAll(newIndex);
    }

    @SafeVarargs
    private final void fireHooks(HookPoint point, HookContext ctx, String methodName, Object... args) {
        List<AgentHook> pointHooks = hooksByPoint.get(point);
        if (pointHooks == null || pointHooks.isEmpty()) {
            return;
        }
        for (AgentHook hook : pointHooks) {
            try {
                switch (methodName) {
                    case "preLlmCall" -> hook.preLlmCall(ctx);
                    case "postLlmCall" -> hook.postLlmCall(ctx);
                    case "preToolUse" -> hook.preToolUse(ctx);
                    case "postToolUse" -> hook.postToolUse(ctx);
                    case "onError" -> hook.onError(ctx, (Exception) args[0]);
                    case "onAgentStart" -> hook.onAgentStart(ctx);
                    case "onAgentEnd" -> hook.onAgentEnd(ctx);
                }
            } catch (Exception e) {
                // Hook 异常不阻塞主流程，仅记录错误
                log.error("❌ Hook [{}] 执行异常 (point={}): {}", hook.getName(), point, e.getMessage(), e);
            }
        }
    }
}