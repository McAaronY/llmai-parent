package com.yangyun.llmai.ai.tool;

/**
 * 工具执行位置：决定大模型发起 tool_call 时由谁实际执行。
 *
 * <ul>
 *   <li>{@link #BACKEND}（默认）—— 后端 Java 反射调用，与原有链路一致</li>
 *   <li>{@link #FRONTEND} —— 前端执行（如 navigator.clipboard、localStorage、浏览器 API
 *       等后端无法触发的能力）。LLM 发起调用时，{@link ToolFactory} 不会真正执行 handler，
 *       而是生成占位结果 + 透出 (id, name, args) 给上层，由 HTTP 响应返回给前端，
 *       等前端把执行结果回喂后端后再恢复 LLM 推理</li>
 * </ul>
 *
 * <p>解析大小写不敏感，{@link #from(String)} 接受 {@code "backend"/"BACKEND"/"B"...}
 * 等多种写法，无法识别时退回默认 {@link #BACKEND}。</p>
 */
public enum ToolExecutor {
    BACKEND,
    FRONTEND;

    public static ToolExecutor from(String value) {
        if (value == null || value.isBlank()) {
            return BACKEND;
        }
        try {
            return ToolExecutor.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return BACKEND;
        }
    }
}
