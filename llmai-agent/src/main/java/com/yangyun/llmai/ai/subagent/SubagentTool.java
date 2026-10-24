package com.yangyun.llmai.ai.subagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolHandler;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * Subagent 工具：让 Agent 派出子任务独立执行
 */
@Component
public class SubagentTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(SubagentTool.class);

    private static final Set<String> ALLOWED_TYPES = Set.of("explore", "editor");

    private final SubagentExecutor subagentExecutor;
    private final ObjectMapper objectMapper;

    public SubagentTool(SubagentExecutor subagentExecutor, ObjectMapper objectMapper) {
        this.subagentExecutor = subagentExecutor;
        this.objectMapper = objectMapper;
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        if (argsJson == null || argsJson.isBlank()) {
            return ToolOutcome.terminal("prompt 不能为空");
        }

        Map<String, Object> args = parseArgs(argsJson);
        String prompt = extractRequired(args, "prompt", "任务描述不能为空");
        String agentType = extractDefault(args, "agent_type", "explore");

        if (!ALLOWED_TYPES.contains(agentType)) {
            return ToolOutcome.terminal("不支持的 agent_type: '" + agentType + "'，只能是 explore 或 editor");
        }

        try {
            SubagentResult result;
            if ("editor".equals(agentType)) {
                result = subagentExecutor.runEditor(null, prompt);
            } else {
                result = subagentExecutor.runExplore(null, prompt);
            }

            if (!result.success()) {
                return ToolOutcome.error("子任务执行失败: " + result.errorMessage());
            }

            return ToolOutcome.ok(result.summary());
        } catch (Exception e) {
            log.error("❌ task 工具执行失败: {}", e.getMessage(), e);
            return ToolOutcome.error("执行异常: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseArgs(String argsJson) throws Exception {
        JsonNode node = objectMapper.readTree(argsJson);
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        node.fields().forEachRemaining(e -> map.put(e.getKey(), e.getValue()));
        return map;
    }

    private String extractRequired(Map<String, Object> args, String key, String errorMsg) {
        Object val = args.get(key);
        if (val == null) {
            throw new IllegalArgumentException(errorMsg);
        }
        return val.toString();
    }

    private String extractDefault(Map<String, Object> args, String key, String defaultValue) {
        Object val = args.get(key);
        return val != null ? val.toString() : defaultValue;
    }
}
