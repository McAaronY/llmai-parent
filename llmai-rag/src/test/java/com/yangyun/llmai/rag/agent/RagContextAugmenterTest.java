package com.yangyun.llmai.rag.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Agent 自动注入：命中才注入、没有知识库不检索、异常不影响对话。 */
@ExtendWith(MockitoExtension.class)
class RagContextAugmenterTest {

  @Mock private RagRetriever retriever;

  private RagProperties properties;
  private RagContextAugmenter augmenter;

  @BeforeEach
  void setUp() {
    properties = new RagProperties();
    augmenter = new RagContextAugmenter(retriever, properties);
  }

  @Test
  @DisplayName("声明了知识库的 Agent 会拿到检索片段")
  void injectsRetrievedBlock() {
    Agent agent =
        Agent.builder("financeAgent")
            .ragMetadata(Map.of("knowledge-bases", List.of("finance-glossary")))
            .build();
    when(retriever.contextBlock(List.of("finance-glossary"), "什么是市盈率"))
        .thenReturn("【知识库资料 · 向量检索结果】市盈率 = 股价 / 每股收益");

    String block = augmenter.augment(agent, "什么是市盈率", "session-1");

    assertThat(block).contains("市盈率 = 股价 / 每股收益");
  }

  @Test
  @DisplayName("没有声明知识库的 Agent 不触发检索")
  void skipsAgentsWithoutKnowledgeBase() {
    Agent agent = Agent.builder("chatAgent").build();

    assertThat(augmenter.augment(agent, "你好", "session-1")).isEmpty();
    verify(retriever, never()).contextBlock(anyList(), anyString());
  }

  @Test
  @DisplayName("rag-metadata 里 auto-inject=false 时不自动注入（只用 knowledgeSearch 工具）")
  void respectsAutoInjectFlag() {
    Agent agent =
        Agent.builder("chatAgent")
            .ragMetadata(Map.of("knowledge-bases", List.of("kb1"), "auto-inject", false))
            .build();

    assertThat(augmenter.augment(agent, "你好", "session-1")).isEmpty();
    verify(retriever, never()).contextBlock(anyList(), anyString());
  }

  @Test
  @DisplayName("全局关闭自动注入时返回空")
  void globalAutoInjectOff() {
    properties.setAutoInject(false);
    Agent agent =
        Agent.builder("financeAgent")
            .ragMetadata(Map.of("knowledge-bases", List.of("kb1")))
            .build();

    assertThat(augmenter.augment(agent, "问题", "session-1")).isEmpty();
  }

  @Test
  @DisplayName("检索抛异常时返回空串，不影响本轮对话")
  void failureReturnsEmpty() {
    Agent agent =
        Agent.builder("financeAgent")
            .ragMetadata(Map.of("knowledge-bases", List.of("kb1")))
            .build();
    when(retriever.contextBlock(anyList(), anyString()))
        .thenThrow(new IllegalStateException("Qdrant 不可用"));

    assertThat(augmenter.augment(agent, "问题", "session-1")).isEmpty();
  }
}
