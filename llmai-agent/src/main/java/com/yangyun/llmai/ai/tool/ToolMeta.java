package com.yangyun.llmai.ai.tool;

import java.util.List;
import java.util.Map;

/**
 * 动态工具元数据，可存入DB/Redis。
 *
 * <p>{@code executor} 决定工具被调用时由谁执行（后端/前端），具体语义见 {@link ToolExecutor}。</p>
 */
public record ToolMeta(
        String funcName,
        String description,
        Map<String, Object> parametersSchema,
        List<String> allowedAgents,
        ToolExecutor executor
) {
    /** 兼容老调用方：默认 executor = BACKEND */
    public ToolMeta(String funcName, String description,
                    Map<String, Object> parametersSchema, List<String> allowedAgents) {
        this(funcName, description, parametersSchema, allowedAgents, ToolExecutor.BACKEND);
    }
}