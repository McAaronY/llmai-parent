package com.yangyun.llmai.rag.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** knowledgeSearch 工具：开关、命中、无命中、失败四种回喂文案。 */
@ExtendWith(MockitoExtension.class)
class RagToolsTest {

  @Mock private RagRetriever retriever;

  private RagProperties properties;
  private RagTools tools;

  @BeforeEach
  void setUp() {
    properties = new RagProperties();
    tools = new RagTools(retriever, properties);
  }

  @Test
  @DisplayName("RAG 关闭时明确告知模型不要查知识库")
  void disabledToolExplainsWhy() {
    properties.setEnabled(false);
    String result = tools.knowledgeSearch("年假", null);
    assertThat(result).startsWith("【知识库检索失败】").contains("未启用");
  }

  @Test
  @DisplayName("关键词为空时要求模型重新组织检索词")
  void blankQueryRejected() {
    String result = tools.knowledgeSearch("   ", null);
    assertThat(result).startsWith("【知识库检索失败】").contains("检索关键词");
  }

  @Test
  @DisplayName("命中时返回出处、相似度与正文，并附回答约束")
  void hitFormatsResult() {
    when(retriever.search(anyList(), any(), isNull(), isNull()))
        .thenReturn(
            List.of(
                new RagDtos.SearchHit(
                    "p1", "finance-glossary", 1L, "金融术语", 0, 0.912, "市盈率 = 股价 / 每股收益")));

    String result = tools.knowledgeSearch("市盈率", "finance-glossary");

    assertThat(result).startsWith("【知识库检索结果】");
    assertThat(result).contains("finance-glossary").contains("金融术语").contains("0.912");
    assertThat(result).contains("市盈率 = 股价 / 每股收益");
    assertThat(result).contains("标注出处");
  }

  @Test
  @DisplayName("无命中时给出下一步指令，让模型直说没有")
  void noHitGivesNextStep() {
    when(retriever.search(anyList(), any(), isNull(), isNull())).thenReturn(List.of());

    String result = tools.knowledgeSearch("年假", null);

    assertThat(result).startsWith("【知识库无结果】");
    assertThat(result).contains("换一个更短/更通用的关键词").contains("知识库里没有");
  }

  @Test
  @DisplayName("检索失败时前缀可被工具缓存黑名单识别，并带原因")
  void failureReturnsReadableReason() {
    when(retriever.search(anyList(), any(), isNull(), isNull()))
        .thenThrow(new IllegalStateException("Qdrant 不可用"));

    String result = tools.knowledgeSearch("年假", null);

    assertThat(result).startsWith("【知识库检索失败】").contains("Qdrant 不可用");
    assertThat(result).contains("下一步");
  }
}
