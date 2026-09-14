package com.yangyun.llmai.ai.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.memory.MemoryEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("LLM 客户端：附件只影响本轮模型输入，上下文记忆使用文字摘要")
class LlmChatClientAttachmentMemoryTest {

    private static final String SESSION = "file-text-session";
    private static final String AGENT = "chatAgent";

    private TestGraph graph;
    private Agent agent;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        graph.semanticProps.setEnabled(false);
        agent = Agent.builder(AGENT)
                .description("通用对话")
                .systemPrompt("你是智能助手")
                .memoryEnabled(true)
                .build();
        graph.registry.registerOrReplace(agent);
    }

    @Test
    void attachmentsDoNotPolluteMemoryHistory() throws Exception {
        String summary = "用户上传 note.txt\n本地路径: /tmp/note.txt";
        ContentPart textAttachment = new ContentPart("text", "文件正文内容", null, null);
        graph.http.script(openAiText("已读取附件"), openAiText("我记得刚才的文件摘要"));

        graph.chatClient.runWithToolsResult(agent, summary, List.of(textAttachment), SESSION);
        JsonNode firstUser = messages(0).get(1);
        assertThat(firstUser.get("role").asText()).isEqualTo("user");
        assertThat(firstUser.get("content").isArray()).isTrue();
        assertThat(firstUser.get("content").get(0).get("type").asText()).isEqualTo("text");
        assertThat(firstUser.get("content").get(0).get("text").asText()).isEqualTo(summary);
        assertThat(firstUser.get("content").get(1).get("text").asText()).isEqualTo("文件正文内容");

        List<MemoryEntry> history = graph.memory.getHistory(SESSION, AGENT);
        assertThat(history).extracting(MemoryEntry::role).containsExactly("user", "assistant");
        assertThat(history.getFirst().content()).isEqualTo(summary);
        assertThat(history.getFirst().content()).doesNotContain("文件正文内容");

        graph.chatClient.runWithToolsResult(agent, "你记得那个文件吗？", SESSION);
        List<JsonNode> second = messages(1);
        assertThat(second).extracting(node -> node.get("role").asText())
                .containsExactly("system", "user", "assistant", "user");
        assertThat(second.get(1).get("content").asText()).isEqualTo(summary);
        assertThat(second.get(3).get("content").asText()).isEqualTo("你记得那个文件吗？");
    }

    private List<JsonNode> messages(int requestIndex) {
        List<JsonNode> list = new ArrayList<>();
        graph.http.capturedRequests.get(requestIndex).get("messages").forEach(list::add);
        return list;
    }

    private String openAiText(String content) throws Exception {
        Map<String, Object> message = Map.of("role", "assistant", "content", content);
        Map<String, Object> choice = Map.of("index", 0, "finish_reason", "stop", "message", message);
        Map<String, Object> body = Map.of("choices", List.of(choice), "usage", Map.of("total_tokens", 30));
        return graph.objectMapper.writeValueAsString(body);
    }
}
