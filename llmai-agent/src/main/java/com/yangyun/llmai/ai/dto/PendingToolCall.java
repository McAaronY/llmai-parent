package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 等待前端执行的工具调用：当 LLM 调用的工具声明为 {@code executor=FRONTEND} 时，
 * 后端不会真正执行，而是把这一条调用原样透传给前端。
 *
 * <p>前端在浏览器/客户端侧执行完后，需要把 (id, result) 回喂后端继续推理。</p>
 *
 * <p>字段说明：</p>
 * <ul>
 *   <li>{@code id} — OpenAI tool_call.id，用于后续回喂时关联</li>
 *   <li>{@code name} — 工具函数名（与 {@code @AgentTool.name()} 一致）</li>
 *   <li>{@code arguments} — 工具入参（原始 JSON 字符串，原样回传）</li>
 * </ul>
 */
public record PendingToolCall(
        @JsonProperty("id") String id,
        @JsonProperty("name") String name,
        @JsonProperty("arguments") String arguments
) {}
