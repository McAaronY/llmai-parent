package com.yangyun.llmai.ai.hook;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 指标采集 Hook
 * <p>
 * 采集并上报关键指标到 Micrometer：
 * - LLM 调用次数、耗时、Token 消耗
 * - 工具调用次数、耗时、成功/失败率
 * - Agent 会话轮次
 */
@Component
public class MetricsHook implements AgentHook {

    private static final Logger log = LoggerFactory.getLogger(MetricsHook.class);

    private static final Set<HookPoint> POINTS = EnumSet.of(
            HookPoint.POST_LLM_CALL,
            HookPoint.POST_TOOL_USE,
            HookPoint.ON_AGENT_END,
            HookPoint.ON_ERROR
    );

    private final MeterRegistry meterRegistry;
    private final ConcurrentHashMap<String, Timer> llmTimers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Timer> toolTimers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Counter> toolCounters = new ConcurrentHashMap<>();

    public MetricsHook(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    public String getName() {
        return "metrics";
    }

    @Override
    public Set<HookPoint> getHookPoints() {
        return POINTS;
    }

    @Override
    public int getOrder() {
        return 20; // 审计日志之后
    }

    @Override
    public void postLlmCall(HookContext ctx) {
        String agent = ctx.getAgent().getName();
        String model = ctx.getLlmResult() != null ? ctx.getLlmResult().model() : "unknown";

        // LLM 调用计数
        Counter.builder("agent.llm.calls")
                .tag("agent", agent)
                .tag("model", sanitize(model))
                .register(meterRegistry)
                .increment();

        // Token 统计
        if (ctx.getLlmResult() != null && ctx.getLlmResult().usage() != null) {
            Counter.builder("agent.llm.tokens.input")
                    .tag("agent", agent)
                    .register(meterRegistry)
                    .increment(ctx.getLlmResult().usage().promptTokens());
            Counter.builder("agent.llm.tokens.output")
                    .tag("agent", agent)
                    .register(meterRegistry)
                    .increment(ctx.getLlmResult().usage().completionTokens());
        }
    }

    @Override
    public void postToolUse(HookContext ctx) {
        com.yangyun.llmai.ai.tool.ToolOutcome outcome = ctx.getToolOutcome();
        if (outcome == null) return;

        String agent = ctx.getAgent().getName();
        String tool = ctx.getToolCall() != null ? ctx.getToolCall().function().name() : "unknown";
        boolean success = !outcome.terminate() || outcome.textOrEmpty() != null; // 简化判断

        // 工具调用计数
        Counter.builder("agent.tool.calls")
                .tag("agent", agent)
                .tag("tool", sanitize(tool))
                .tag("status", success ? "success" : "failure")
                .register(meterRegistry)
                .increment();
    }

    @Override
    public void onAgentEnd(HookContext ctx) {
        Counter.builder("agent.sessions.completed")
                .tag("agent", ctx.getAgent().getName())
                .register(meterRegistry)
                .increment();

        Counter.builder("agent.rounds")
                .tag("agent", ctx.getAgent().getName())
                .register(meterRegistry)
                .increment(ctx.getRound());
    }

    @Override
    public void onError(HookContext ctx, Exception e) {
        Counter.builder("agent.errors")
                .tag("agent", ctx.getAgent().getName())
                .tag("error", sanitize(e.getClass().getSimpleName()))
                .register(meterRegistry)
                .increment();
    }

    private String sanitize(String s) {
        if (s == null) return "unknown";
        return s.replaceAll("[^a-zA-Z0-9._-]", "_");
    }
}