package com.yangyun.llmai.ai.hook;

import com.yangyun.llmai.ai.tool.ToolCall;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * 审计日志 Hook
 * <p>
 * 记录所有工具调用的审计日志：Agent、工具名、参数摘要、结果摘要、耗时。
 * 同时记录 LLM 调用的基本信息。
 */
@Component
public class AuditLogHook implements AgentHook {

    private static final Logger log = LoggerFactory.getLogger(AuditLogHook.class);

    private static final Set<HookPoint> POINTS = EnumSet.of(
            HookPoint.PRE_LLM_CALL,
            HookPoint.POST_LLM_CALL,
            HookPoint.PRE_TOOL_USE,
            HookPoint.POST_TOOL_USE,
            HookPoint.ON_AGENT_START,
            HookPoint.ON_AGENT_END
    );

    // 简单的线程本地存储，用于计算耗时
    private final ThreadLocal<Long> llmStartTime = new ThreadLocal<>();
    private final ThreadLocal<Long> toolStartTime = new ThreadLocal<>();

    @Override
    public String getName() {
        return "audit-log";
    }

    @Override
    public Set<HookPoint> getHookPoints() {
        return POINTS;
    }

    @Override
    public int getOrder() {
        return 10; // 早期执行，确保先记录开始时间
    }

    @Override
    public void onAgentStart(HookContext ctx) {
        log.info("🚀 Agent 启动: agent={}, session={}, round={}",
                ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound());
    }

    @Override
    public void onAgentEnd(HookContext ctx) {
        log.info("🏁 Agent 结束: agent={}, session={}, round={}",
                ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound());
    }

    @Override
    public void preLlmCall(HookContext ctx) {
        llmStartTime.set(System.currentTimeMillis());
        log.debug("📤 LLM 请求发送preLLMCall: agent={}, session={}, round={}, messages={}, tools={}",
                ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound(),
                ctx.getMessages() != null ? ctx.getMessages().size() : 0,
                ctx.getLlmTools() != null ? ctx.getLlmTools().size() : 0);
    }

    @Override
    public void postLlmCall(HookContext ctx) {
        Long start = llmStartTime.get();
        llmStartTime.set(0L);
        long duration = start != null ? System.currentTimeMillis() - start : -1;
        int toolCalls = ctx.getLlmResult() != null && ctx.getLlmResult().hasPendingToolCalls()
                ? ctx.getLlmResult().pendingToolCalls().size() : 0;
        log.info("📥 LLM 响应接收: agent={}, session={}, round={}, duration={}ms, model={}, toolCalls={}, tokens={}",
                ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound(), duration,
                ctx.getLlmResult() != null ? ctx.getLlmResult().model() : "unknown",
                toolCalls,
                ctx.getLlmResult() != null ? ctx.getLlmResult().usage() : "unknown");
    }

    @Override
    public void preToolUse(HookContext ctx) {
        toolStartTime.set(System.currentTimeMillis());
        ToolCall call = ctx.getToolCall();
        if (call != null) {
            String argsPreview = previewArgs(call.function().arguments());
            log.info("🔧 工具调用开始: agent={}, session={}, round={}, tool={}, args={}",
                    ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound(),
                    call.function().name(), argsPreview);
        }
    }

    @Override
    public void postToolUse(HookContext ctx) {
        Long start = toolStartTime.get();
        toolStartTime.set(0L);
        long duration = start != null ? System.currentTimeMillis() - start : -1;
        ToolCall call = ctx.getToolCall();
        ToolOutcome outcome = ctx.getToolOutcome();
        if (call != null) {
            String resultPreview = outcome != null ? previewResult(outcome.textOrEmpty()) : "no-result";
            String status = outcome != null && outcome.terminate() ? "TERMINAL" : "OK";
            log.info("✅ 工具调用完成: agent={}, session={}, round={}, tool={}, duration={}ms, status={}, result={}",
                    ctx.getAgent().getName(), ctx.getSessionId(), ctx.getRound(),
                    call.function().name(), duration, status, resultPreview);
        }
    }

    private String previewArgs(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) return "{}";
        try {
            // 简单截断，避免日志过大
            return argsJson.length() > 200 ? argsJson.substring(0, 200) + "..." : argsJson;
        } catch (Exception e) {
            return argsJson;
        }
    }

    private String previewResult(String result) {
        if (result == null || result.isBlank()) return "(empty)";
        return result.length() > 200 ? result.substring(0, 200) + "..." : result;
    }
}