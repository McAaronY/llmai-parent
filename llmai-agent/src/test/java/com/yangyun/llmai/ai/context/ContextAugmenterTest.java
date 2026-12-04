package com.yangyun.llmai.ai.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 上下文增强扩展点（RAG 对接入口）的接线测试：增强内容必须真的进入 system 消息。 */
class ContextAugmenterTest {

  @Test
  @DisplayName("增强器返回的内容会拼进 system 消息")
  void augmenterContentGoesIntoSystemMessage() throws Exception {
    TestGraph graph = TestGraph.create();
    graph.chatClient.setContextAugmenters(
        List.of(
            new ContextAugmenter() {
              @Override
              public String augment(Agent agent, String userQuery, String sessionId) {
                return "【知识库资料】公司年假为 10 天。";
              }
            }));
    Agent agent = Agent.builder("ragAgent").systemPrompt("你是制度问答助手").build();
    graph.http.script("年假是 10 天。");

    graph.chatClient.runWithTools(agent, "年假有几天？", "rag-session");

    String system = graph.http.lastRequest().path("messages").get(0).path("content").asText();
    assertThat(system).contains("你是制度问答助手");
    assertThat(system).contains("【知识库资料】公司年假为 10 天。");
  }

  @Test
  @DisplayName("增强器抛异常时不影响对话，按原流程继续")
  void augmenterFailureDoesNotBreakChat() throws Exception {
    TestGraph graph = TestGraph.create();
    graph.chatClient.setContextAugmenters(
        List.of(
            new ContextAugmenter() {
              @Override
              public String augment(Agent agent, String userQuery, String sessionId) {
                throw new IllegalStateException("向量库不可用");
              }
            }));
    Agent agent = Agent.builder("ragAgent").systemPrompt("你是助手").build();
    graph.http.script("正常回答");

    String answer = graph.chatClient.runWithTools(agent, "你好", "rag-session");

    assertThat(answer).contains("正常回答");
    String system = graph.http.lastRequest().path("messages").get(0).path("content").asText();
    assertThat(system).doesNotContain("向量库不可用");
  }

  @Test
  @DisplayName("按 order 排序执行，多个增强器结果按顺序拼接")
  void augmentersAreOrdered() throws Exception {
    TestGraph graph = TestGraph.create();
    ContextAugmenter second =
        new ContextAugmenter() {
          @Override
          public String augment(Agent agent, String userQuery, String sessionId) {
            return "B";
          }

          @Override
          public int order() {
            return 200;
          }
        };
    ContextAugmenter first =
        new ContextAugmenter() {
          @Override
          public String augment(Agent agent, String userQuery, String sessionId) {
            return "A";
          }

          @Override
          public int order() {
            return 10;
          }
        };
    graph.chatClient.setContextAugmenters(List.of(second, first));
    Agent agent = Agent.builder("ragAgent").systemPrompt("你是助手").build();
    graph.http.script("ok");

    graph.chatClient.runWithTools(agent, "问题", "rag-session");

    String system = graph.http.lastRequest().path("messages").get(0).path("content").asText();
    assertThat(system.indexOf("A")).isLessThan(system.indexOf("B"));
  }
}
