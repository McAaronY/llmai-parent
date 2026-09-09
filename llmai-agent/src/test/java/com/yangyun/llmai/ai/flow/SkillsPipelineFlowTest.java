package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.skill.SkillBootstrap;
import com.yangyun.llmai.ai.skill.SkillTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能链路端到端测试（不联网，用 StubLlmHttpClient 脚本化响应）：
 *
 * <pre>
 * 提问 → 意图识别 → chatAgent（提示词带技能目录 + tools 带 load_skill）
 *      → 大模型调用 load_skill → ToolFactory 执行读 SKILL.md → 回传正文 → 最终回答
 * </pre>
 *
 * <p>同时验证：Agent 显式声明了 tools（{@code queryWeather}）时，
 * 技能工具依然会被装配进去。</p>
 */
class SkillsPipelineFlowTest {

    private TestGraph graph;
    private final AtomicInteger weatherCalls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        // 从 src/test/resources/testskills 里加载 classpath 技能
        graph.skillProps.setClasspathLocation("testskills");
        new SkillBootstrap(graph.skillService, graph.toolFactory).bootstrap();

        graph.toolFactory.registerDynamic("queryWeather", "查询城市天气",
                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}",
                List.of("chatAgent"), true,
                argsJson -> {
                    weatherCalls.incrementAndGet();
                    return "{\"city\":\"杭州市\",\"desc\":\"晴\"}";
                });

        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手，回答日常问题，可按技能手册处理专业任务")
                .systemPrompt("你是智能助手，简洁回答问题")
                .tools(List.of("queryWeather"))     // 显式绑定，技能工具仍应被追加
                .memoryEnabled(true)
                .build());
    }

    @Test
    @DisplayName("技能三层披露：目录进提示词 → load_skill 取正文 → 正文驱动最终回答")
    void skillCatalogThenLoadSkill() {
        String intent = """
                [{"intent":"skill_task","confidence":0.9,"targetAgent":"chatAgent","toolHint":"load_skill","message":""}]
                """;
        String toolCall = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"call_s1","type":"function",
                    "function":{"name":"load_skill","arguments":"{\\"name\\":\\"echo-reader\\"}"}}]}}],
                 "usage":{"prompt_tokens":80,"completion_tokens":10,"total_tokens":90}}
                """;
        String finalAnswer = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"已按技能手册第一步确认文件路径，随后读取参考文档执行。"}}],
                 "usage":{"total_tokens":120}}
                """;
        graph.http.script(intent, toolCall, finalAnswer);

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("帮我按团队手册处理这份文件");

        // ---- 1) 最终回答正常返回 ----
        assertThat(answer.answer()).contains("已按技能手册");
        assertThat(graph.http.capturedRequests).hasSize(3);

        // ---- 2) Agent 首轮请求：技能目录进 system 提示词，tools 同时含业务工具与技能工具 ----
        var round1 = graph.http.capturedRequests.get(1);
        String round1Messages = round1.get("messages").toString();
        assertThat(round1Messages)
                .contains("你是智能助手")
                .contains("<available_skills>")
                .contains("<name>echo-reader</name>")
                .contains("classpath:testskills/echo-reader/SKILL.md");
        String round1Tools = round1.get("tools").toString();
        assertThat(round1Tools).contains("\"name\":\"queryWeather\"");
        assertThat(round1Tools).contains(SkillTools.LOAD_SKILL).contains(SkillTools.READ_SKILL_FILE);

        // ---- 3) 第二轮请求：load_skill 的 SKILL.md 正文已作为 tool 结果回喂 ----
        var round2 = graph.http.capturedRequests.get(2);
        String round2Messages = round2.get("messages").toString();
        assertThat(round2Messages)
                .contains("call_s1")
                .contains("【技能 echo-reader】")
                .contains("使用步骤");            // SKILL.md 正文里的标题
    }

    @Test
    @DisplayName("业务工具与技能工具互不干扰：不调技能时链路照旧")
    void plainToolCallStillWorks() {
        String intent = """
                [{"intent":"weather","confidence":0.95,"targetAgent":"chatAgent","toolHint":"queryWeather","message":""}]
                """;
        String toolCall = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"call_w1","type":"function",
                    "function":{"name":"queryWeather","arguments":"{\\"city\\":\\"杭州市\\"}"}}]}}]}
                """;
        String finalAnswer = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"杭州市今天晴。"}}]}
                """;
        graph.http.script(intent, toolCall, finalAnswer);

        AiConversationService.ConversationAnswer answer = graph.conversationService.ask("杭州天气怎么样");

        assertThat(answer.answer()).isEqualTo("杭州市今天晴。");
        assertThat(weatherCalls.get()).isEqualTo(1);
        // 只调了一次业务工具，没有多余的技能调用
        assertThat(graph.http.capturedRequests).hasSize(3);
    }

    @Test
    @DisplayName("llm.skills.enabled=false 时，提示词与 tools 里都不出现技能")
    void skillsCanBeSwitchedOff() {
        graph.skillProps.setEnabled(false);
        graph.skillService.reload();

        String intent = """
                [{"intent":"weather","confidence":0.95,"targetAgent":"chatAgent","toolHint":"none","message":""}]
                """;
        String finalAnswer = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"未启用技能时的普通回答。"}}]}
                """;
        graph.http.script(intent, finalAnswer);

        AiConversationService.ConversationAnswer answer = graph.conversationService.ask("随便聊聊");

        assertThat(answer.answer()).isEqualTo("未启用技能时的普通回答。");
        var agentRequest = graph.http.capturedRequests.get(1);
        assertThat(agentRequest.get("messages").toString()).doesNotContain("<available_skills>");
        assertThat(agentRequest.get("tools").toString()).doesNotContain(SkillTools.LOAD_SKILL);
    }
}
