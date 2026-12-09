package com.yangyun.app.controller;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.dto.TokenUsage;
import java.util.List;
import java.util.Map;

/** 浏览器 Agent 中转接口的数据传输对象。 */
public final class BrowserAgentDtos {

  private BrowserAgentDtos() {}

  /** 单次模型调用请求：messages 与 tools 原样透传给模型，不含任何角色/会话语义。 */
  public record CompleteRequest(
      List<ChatMessage> messages,
      List<Map<String, Object>> tools,
      Double temperature,
      Integer maxTokens) {}

  /** 单次模型调用响应：只有本轮模型输出，不含会话状态。 */
  public record CompleteResponse(
      String text, List<ToolCallItem> toolCalls, TokenUsage usage, String model) {}

  /** 工具调用项（模型返回的 name 为工具名，arguments 为参数 JSON 字符串）。 */
  public record ToolCallItem(String id, String name, String arguments) {}

  /** 后端可提供给浏览器 Agent 的工具清单项。 */
  public record ToolMetaItem(
      String name,
      String description,
      Map<String, Object> inputSchema,
      String source,
      boolean requiresAuth) {}

  /** 后端工具执行请求。 */
  public record ExecuteToolRequest(String name, Map<String, Object> arguments) {}

  /** 后端工具执行响应。 */
  public record ExecuteToolResponse(String result) {}
}
