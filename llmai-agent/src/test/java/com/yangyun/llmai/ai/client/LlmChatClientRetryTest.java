package com.yangyun.llmai.ai.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 模型请求失败后的重试序列测试（主模型超时 → 备用模型 → 回切主模型）。 */
class LlmChatClientRetryTest {

  private static ResolvedConfig config(String model) {
    return new ResolvedConfig("https://gw.example/v1", "key", model, 0.3, 8192, true);
  }

  @Test
  void 默认两次重试_先备用模型再回切原模型() {
    ResolvedConfig original = config("MiniCPM-V-4.7-35B-A3B");
    List<ResolvedConfig> retries =
        LlmChatClient.buildRetryConfigs(original, List.of("openrouter/free"), 2, null);
    assertThat(retries)
        .extracting(ResolvedConfig::model)
        .containsExactly("openrouter/free", "MiniCPM-V-4.7-35B-A3B");
    // 备用模型复用原连接与参数，仅换模型名
    assertThat(retries.get(0).baseUrl()).isEqualTo(original.baseUrl());
    assertThat(retries.get(0).apiKey()).isEqualTo(original.apiKey());
  }

  @Test
  void 原模型不在备用列表时仍能重试_这是原来不生效的场景() {
    ResolvedConfig original = config("MiniCPM-V-4.7-35B-A3B");
    // DefaultModelRouter.nextFallback 遇到当前模型不在 fallback 列表会返回 null → 以前不重试
    List<ResolvedConfig> retries =
        LlmChatClient.buildRetryConfigs(original, List.of("openrouter/free"), 2, null);
    assertThat(retries).hasSize(2);
    assertThat(retries.get(0).model()).isEqualTo("openrouter/free");
  }

  @Test
  void 无备用模型时只回切原模型一次() {
    ResolvedConfig original = config("MiniCPM-V-4.7-35B-A3B");
    assertThat(LlmChatClient.buildRetryConfigs(original, List.of(), 2, null))
        .extracting(ResolvedConfig::model)
        .containsExactly("MiniCPM-V-4.7-35B-A3B");
  }

  @Test
  void 次数配置为1时只走备用模型不回切() {
    ResolvedConfig original = config("main");
    assertThat(LlmChatClient.buildRetryConfigs(original, List.of("backup"), 1, null))
        .extracting(ResolvedConfig::model)
        .containsExactly("backup");
  }

  @Test
  void 次数配置为0时不重试() {
    assertThat(LlmChatClient.buildRetryConfigs(config("main"), List.of("backup"), 0, null))
        .isEmpty();
  }

  @Test
  void 备用模型与原模型相同则不重复请求() {
    assertThat(LlmChatClient.buildRetryConfigs(config("main"), List.of("main"), 2, null))
        .extracting(ResolvedConfig::model)
        .containsExactly("main");
  }

  @Test
  void 跨供应商备用模型使用独立连接参数() {
    ResolvedConfig original = config("MiniCPM-V-4.7-35B-A3B");
    ResolvedConfig fallback =
        new ResolvedConfig(
            "https://api-inference.modelscope.cn/v1",
            "ms-key",
            "deepseek-ai/DeepSeek-V4.1-Flash-1017",
            0.3,
            8192,
            true);
    List<ResolvedConfig> retries =
        LlmChatClient.buildRetryConfigs(original, List.of(), 2, fallback);
    assertThat(retries).hasSize(2);
    assertThat(retries.get(0)).isEqualTo(fallback);
    assertThat(retries.get(0).baseUrl()).isEqualTo("https://api-inference.modelscope.cn/v1");
    assertThat(retries.get(1)).isEqualTo(original);
  }
}
