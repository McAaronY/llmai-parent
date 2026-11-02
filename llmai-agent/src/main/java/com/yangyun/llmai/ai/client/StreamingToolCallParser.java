package com.yangyun.llmai.ai.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 流式增量工具调用解析器。
 *
 * <p>从 SSE chunk 中实时解析 {@code tool_calls}，
 * 支持跨 chunk 的 {@code arguments} 截断恢复。
 * 一旦检测到完整的 tool_call，立即回调 {@code onToolCallReady}。
 */
public class StreamingToolCallParser {

    private static final Logger log = LoggerFactory.getLogger(StreamingToolCallParser.class);

    private final ObjectMapper objectMapper;
    private final Consumer<ToolCall> onToolCallReady;

    /** 累积缓冲区 */
    private final StringBuilder buffer = new StringBuilder();

    /** 解析状态 */
    private ParseState state = ParseState.IDLE;

    /** 当前正在解析的 tool_call 索引 */
    private int currentToolIndex = -1;

    /** 已完成的 tool_calls（避免重复触发） */
    private final List<ToolCall> completedCalls = new ArrayList<>();

    public StreamingToolCallParser(ObjectMapper objectMapper, Consumer<ToolCall> onToolCallReady) {
        this.objectMapper = objectMapper;
        this.onToolCallReady = onToolCallReady;
    }

    /**
     * 喂入一个 SSE data 字段（已去掉 "data: " 前缀）。
     * 内部会自动提取完整的 tool_call 并回调。
     *
     * @param chunkData SSE data 内容（单行 JSON 片段）
     */
    public void feed(String chunkData) {
        if (chunkData == null || chunkData.isBlank()) {
            return;
        }
        buffer.append(chunkData);
        tryExtractToolCalls();
    }

    /**
     * 重置解析器状态（新一轮 LLM 调用时调用）。
     */
    public void reset() {
        buffer.setLength(0);
        state = ParseState.IDLE;
        currentToolIndex = -1;
        completedCalls.clear();
    }

    /** 尝试从缓冲区提取完整的 tool_calls */
    private void tryExtractToolCalls() {
        // 简单策略：尝试将整个缓冲区作为 JSON 解析
        // 如果解析成功且包含 tool_calls，提取新的
        String json = buffer.toString();
        if (json.isBlank()) {
            return;
        }

        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode toolCallsNode = root.path("tool_calls");
            if (!toolCallsNode.isArray() || toolCallsNode.isEmpty()) {
                return; // 无 tool_calls 或不完整
            }

            // 遍历 tool_calls，找出新完成的
            for (int i = 0; i < toolCallsNode.size(); i++) {
                JsonNode callNode = toolCallsNode.get(i);

                // 检查是否已处理过
                if (i < completedCalls.size()) {
                    continue;
                }

                // 验证完整性：必须有 id, type, function.name, function.arguments
                if (!isToolCallComplete(callNode)) {
                    // 当前 tool_call 不完整（如 arguments 截断），停止
                    break;
                }

                // 解析为 ToolCall
                ToolCall toolCall = parseToolCall(callNode);
                if (toolCall != null) {
                    completedCalls.add(toolCall);
                    log.debug("🎯 流式解析到完整 tool_call: {} ({})", toolCall.function().name(), toolCall.id());
                    onToolCallReady.accept(toolCall);
                }
            }

            // 清理已处理的缓冲区（保留未完成部分）
            // 简单做法：保留最后一个不完整的 tool_call 及其之后的内容
            // 这里为了安全，不清理 buffer，只依赖 completedCalls 去重
            // 实际生产可优化：找到最后一个完整 call 的结束位置，截断 buffer

        } catch (Exception e) {
            // JSON 解析失败：buffer 可能不完整，等待更多数据
            // 不记错误日志，避免刷屏
        }
    }

    /** 判断 tool_call 是否完整 */
    private boolean isToolCallComplete(JsonNode node) {
        if (node == null || !node.isObject()) {
            return false;
        }
        // 必须字段
        String id = node.path("id").asText(null);
        String type = node.path("type").asText(null);
        JsonNode function = node.path("function");
        String name = function.path("name").asText(null);
        String arguments = function.path("arguments").asText(null);

        if (id == null || id.isBlank() || type == null || type.isBlank()
                || name == null || name.isBlank() || arguments == null) {
            return false;
        }

        // arguments 必须是合法 JSON（或可解析的对象）
        try {
            objectMapper.readTree(arguments);
        } catch (Exception e) {
            // arguments 截断或格式错误
            return false;
        }
        return true;
    }

    /** 解析单个 tool_call */
    private ToolCall parseToolCall(JsonNode node) {
        try {
            return objectMapper.treeToValue(node, ToolCall.class);
        } catch (Exception e) {
            log.warn("⚠️ tool_call 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /** 解析状态枚举（预留扩展） */
    private enum ParseState {
        IDLE,           // 空闲
        IN_TOOL_CALLS,  // 在 tool_calls 数组中
        IN_ARGUMENTS    // 在 arguments 字符串中
    }
}