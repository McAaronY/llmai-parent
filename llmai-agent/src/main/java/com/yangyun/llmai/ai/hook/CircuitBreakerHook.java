package com.yangyun.llmai.ai.hook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 熔断器 Hook
 * <p>
 * 监控工具调用失败率，连续失败达到阈值时熔断该工具，
 * 后续调用直接返回失败而不执行实际工具，防止雪崩。
 * <p>
 * 熔断状态：CLOSED(正常) -> OPEN(熔断) -> HALF_OPEN(半开探测) -> CLOSED/OPEN
 */
@Component
public class CircuitBreakerHook implements AgentHook {

    private static final Logger log = LoggerFactory.getLogger(CircuitBreakerHook.class);

    private static final Set<HookPoint> POINTS = EnumSet.of(
            HookPoint.PRE_TOOL_USE,
            HookPoint.POST_TOOL_USE
    );

    /** 失败阈值：连续失败多少次触发熔断 */
    @Value("${llm.hooks.circuit-breaker.failure-threshold:5}")
    private int failureThreshold = 5;
    /** 熔断持续时间（毫秒），超时后进入半开状态 */
    @Value("${llm.hooks.circuit-breaker.open-duration-ms:30000}")
    private long openDurationMs = 30000;

    /** 每个工具的连续失败计数 */
    private final Map<String, AtomicInteger> failureCounts = new ConcurrentHashMap<>();
    /** 每个工具的熔断打开时间戳 */
    private final Map<String, Long> openTimestamps = new ConcurrentHashMap<>();
    /** 工具熔断状态 */
    private final Map<String, CircuitState> states = new ConcurrentHashMap<>();

    public CircuitBreakerHook() {
    }

    @Override
    public String getName() {
        return "circuit-breaker";
    }

    @Override
    public Set<HookPoint> getHookPoints() {
        return POINTS;
    }

    @Override
    public int getOrder() {
        return 30; // 指标之后
    }

    @Override
    public void preToolUse(HookContext ctx) {
        String tool = ctx.getToolCall() != null ? ctx.getToolCall().function().name() : "unknown";
        CircuitState state = getState(tool);

        if (state == CircuitState.OPEN) {
            long openTime = openTimestamps.getOrDefault(tool, 0L);
            if (System.currentTimeMillis() - openTime >= openDurationMs) {
                // 熔断超时，转入半开状态探测
                states.put(tool, CircuitState.HALF_OPEN);
                log.warn("🔄 熔断器半开探测: tool={}", tool);
            } else {
                // 仍在熔断期，直接拦截
                log.warn("⚡ 熔断器拦截: tool={}, state=OPEN", tool);
                throw new CircuitBreakerOpenException("工具 " + tool + " 处于熔断状态，暂不可用");
            }
        }
    }

    @Override
    public void postToolUse(HookContext ctx) {
        String tool = ctx.getToolCall() != null ? ctx.getToolCall().function().name() : "unknown";
        com.yangyun.llmai.ai.tool.ToolOutcome outcome = ctx.getToolOutcome();
        boolean success = outcome != null && !outcome.terminate(); // 简化判断

        CircuitState state = getState(tool);

        if (success) {
            // 成功：重置失败计数，关闭熔断
            failureCounts.remove(tool);
            if (state == CircuitState.HALF_OPEN) {
                states.put(tool, CircuitState.CLOSED);
                openTimestamps.remove(tool);
                log.info("✅ 熔断器恢复关闭: tool={}", tool);
            } else if (state == CircuitState.OPEN) {
                // 不应发生：OPEN 状态下不会执行工具
                states.put(tool, CircuitState.CLOSED);
            }
        } else {
            // 失败：增加计数
            int failures = failureCounts.computeIfAbsent(tool, k -> new AtomicInteger()).incrementAndGet();
            if (failures >= failureThreshold && state == CircuitState.CLOSED) {
                states.put(tool, CircuitState.OPEN);
                openTimestamps.put(tool, System.currentTimeMillis());
                log.warn("⚡ 熔断器打开: tool={}, failures={}, threshold={}", tool, failures, failureThreshold);
            }
        }
    }

    private CircuitState getState(String tool) {
        return states.getOrDefault(tool, CircuitState.CLOSED);
    }

    /** 熔断器状态 */
    enum CircuitState {
        CLOSED,   // 正常
        OPEN,     // 熔断
        HALF_OPEN // 半开探测
    }

    /** 熔断器打开异常 */
    public static class CircuitBreakerOpenException extends RuntimeException {
        public CircuitBreakerOpenException(String message) {
            super(message);
        }
    }

    /** 获取工具当前熔断状态（用于监控/管理端点） */
    public CircuitState getCircuitState(String tool) {
        return getState(tool);
    }

    /** 手动重置工具熔断状态 */
    public void reset(String tool) {
        failureCounts.remove(tool);
        openTimestamps.remove(tool);
        states.put(tool, CircuitState.CLOSED);
        log.info("🔄 手动重置熔断器: tool={}", tool);
    }
}