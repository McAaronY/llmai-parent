package com.yangyun.llmai.ai.mcp;

/**
 * MCP 工具调用的结构化结果。
 *
 * @param content 工具返回内容（MCP content 列表拼接后的文本；图片等二进制只给类型标注）
 * @param isError 远端是否把本次调用标记为业务错误（tool error）
 */
public record McpToolCallResult(String content, boolean isError) {}
