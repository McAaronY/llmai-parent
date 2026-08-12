package com.yangyun.app.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.config.properties.AgentConfigProperties;
import com.yangyun.app.memory.AgentMemoryService;
import com.yangyun.app.memory.MemoryEntry;
import com.yangyun.app.tool.GlobalToolInvoker;
import com.yangyun.app.tool.Tool;
import com.yangyun.app.tool.ToolCall;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
@Slf4j
public class OpenAiApiClient {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final AgentConfigProperties configProperties;
    private final AgentMemoryService memoryService;

    private static final int MAX_TOOL_LOOP = 5;

    public OpenAiApiClient(ObjectMapper objectMapper,
                         AgentConfigProperties configProperties,
                           AgentMemoryService memoryService) {
        this.objectMapper = objectMapper;
        this.configProperties = configProperties;
        this.memoryService = memoryService;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }

    public String chat(String systemPrompt, String userPrompt) throws Exception {
        return chatInternal(null, systemPrompt, userPrompt, String.class, null, true);
    }

    public String chat(String systemPrompt, String userPrompt, String agentKey) throws Exception {
        return chatInternal(agentKey, systemPrompt, userPrompt, String.class, null, true);
    }

    public String chat(String systemPrompt, List<Tool> tools) throws Exception {
        return chatInternal(null, systemPrompt, null, String.class, tools, true);
    }

    public String chat(String systemPrompt, String userPrompt, List<Tool> tools) throws Exception {
        return chatInternal(null, systemPrompt, userPrompt, String.class, tools, true);
    }

    public String chat(String systemPrompt, String userPrompt, List<Tool> tools, String agentKey) throws Exception {
        return chatInternal(agentKey, systemPrompt, userPrompt, String.class, tools, true);
    }

    public <T> T chat(String systemPrompt, String userPrompt, Class<T> returnClass) throws Exception {
        return chatInternal(null, systemPrompt, userPrompt, returnClass, null, true);
    }

    public <T> T chat(String systemPrompt, String userPrompt, Class<T> returnClass, String agentKey) throws Exception {
        return chatInternal(agentKey, systemPrompt, userPrompt, returnClass, null, true);
    }

    public <T> T chat(String systemPrompt, String userPrompt, Class<T> returnClass, List<Tool> tools) throws Exception {
        return chatInternal(null, systemPrompt, userPrompt, returnClass, tools, true);
    }

    public <T> T chat(String systemPrompt, String userPrompt, Class<T> returnClass, List<Tool> tools, String agentKey) throws Exception {
        return chatInternal(agentKey, systemPrompt, userPrompt, returnClass, tools, true);
    }

    public <T> T chat(String systemPrompt, String userPrompt, Class<T> returnClass, List<Tool> tools, String agentKey, boolean useContext) throws Exception {
        return chatInternal(agentKey, systemPrompt, userPrompt, returnClass, tools, useContext);
    }

    private <T> T chatInternal(String agentKey,
                               String systemPrompt,
                               String userPrompt,
                               Class<T> returnClass,
                               List<Tool> tools,
                               boolean useContext) throws Exception {
        log.info("agentKey ===== {}",agentKey);
        ResolvedConfig config = resolveConfig(agentKey);

        List<ChatMessage> msgList = new ArrayList<>();

        msgList.add(new ChatMessage("system", systemPrompt));

        if (useContext && config.memoryEnabled() && agentKey != null) {
            List<MemoryEntry> history = memoryService.getRecentHistory(agentKey, configProperties.getMemoryMaxRounds());
            for (MemoryEntry entry : history) {
                msgList.add(new ChatMessage(entry.role(), entry.content()));
            }
        }

        if (userPrompt != null) {
            msgList.add(new ChatMessage("user", userPrompt));
        }

        int loopCount = 0;
        while (loopCount < MAX_TOOL_LOOP) {
            ChatRequest reqBody = new ChatRequest(
                    config.model(), msgList, config.temperature(),
                    tools, tools == null ? null : "auto", config.maxTokens()
            );
            String json = objectMapper.writeValueAsString(reqBody);
            log.info("=======json====={}", json);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(config.baseUrl() + "/chat/completions"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + config.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .timeout(Duration.ofSeconds(60))
                    .build();

            HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info("===response {}", resp.body());

            if (resp.statusCode() != 200) {
                throw new RuntimeException("LLM请求失败 code:" + resp.statusCode() + " body:" + resp.body());
            }

            ChatResp chatResp = objectMapper.readValue(resp.body(), ChatResp.class);
            ChatChoice choice = chatResp.choices().getFirst();

            if (choice.message().content() != null && !choice.message().content().isBlank()) {
                String content = choice.message().content().trim();

                if (useContext && agentKey != null) {
                    if (userPrompt != null) {
                        memoryService.append(agentKey, "user", userPrompt);
                    }
                    memoryService.append(agentKey, "assistant", content);
                }

                if (String.class.equals(returnClass)) {
                    return returnClass.cast(content);
                } else {
                    String json_ = extractJson(content);
                    log.info("json_======{}",json_);
                    return objectMapper.readValue(json_, returnClass);
                }
            }

            if (choice.message().toolCalls() != null && !choice.message().toolCalls().isEmpty()) {
                loopCount++;
                msgList.add(choice.message());

                for (ToolCall toolCall : choice.message().toolCalls()) {
                    String funcName = toolCall.function().name();
                    String argsJson = toolCall.function().arguments();
                    log.info("执行工具：{} 参数：{}", funcName, argsJson);

                    String toolResult = GlobalToolInvoker.execute(funcName, argsJson);
                    msgList.add(new ChatMessage("tool", toolResult, toolCall.id(), null));
                }
                continue;
            }
            break;
        }
        throw new RuntimeException("工具调用达到最大轮次未返回最终回答");
    }

    private ResolvedConfig resolveConfig(String agentKey) {
        String baseUrl = configProperties.getBaseUrl();
        String apiKey = configProperties.getApiKey();
        String model = configProperties.getDefaultModel();
        double temperature = configProperties.getDefaultTemperature();
        int maxTokens = configProperties.getDefaultMaxTokens();
        boolean memoryEnabled = configProperties.isMemoryEnabled();

        if (agentKey != null) {
            AgentConfigProperties.AgentInstance instance = configProperties.resolveAgentConfig(agentKey);
            if (instance != null) {
                if (instance.getBaseUrl() != null && !instance.getBaseUrl().isBlank()) baseUrl = instance.getBaseUrl();
                if (instance.getApiKey() != null && !instance.getApiKey().isBlank()) apiKey = instance.getApiKey();
                if (instance.getModel() != null && !instance.getModel().isBlank()) model = instance.getModel();
                if (instance.getTemperature() != null) temperature = instance.getTemperature();
                if (instance.getMaxTokens() != null) maxTokens = instance.getMaxTokens();
                if (instance.getMemoryEnabled() != null) memoryEnabled = instance.getMemoryEnabled();
            }
        }

        return new ResolvedConfig(baseUrl, apiKey, model, temperature, maxTokens, memoryEnabled);
    }

    private record ResolvedConfig(String baseUrl, String apiKey, String model, double temperature, int maxTokens, boolean memoryEnabled) {}

    private static String extractJson(String content) {
        if (content == null || content.isBlank()) {
            return content;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return content.substring(start, end + 1);
        }
        return content;
    }

    public record ChatRequest(String model, List<ChatMessage> messages, double temperature, List<Tool> tools, String tool_choice, Integer max_tokens) {
        public ChatRequest(String model, List<ChatMessage> messages, double temperature, List<Tool> tools, String tool_choice) {
            this(model, messages, temperature, tools, tool_choice, null);
        }
    }

    public record ChatMessage(String role, String content, String tool_call_id, List<ToolCall> toolCalls) {
        public ChatMessage(String role, String content) {
            this(role, content, null, null);
        }
    }

    public record ChatResp(String id, Long created, String model, String object, List<ChatChoice> choices, Usage usage) {}
    public record ChatChoice(String finish_reason, Integer index, ChatMessage message) {}
    public record Usage(Integer completion_tokens, Integer prompt_tokens, Integer total_tokens) {}
}
