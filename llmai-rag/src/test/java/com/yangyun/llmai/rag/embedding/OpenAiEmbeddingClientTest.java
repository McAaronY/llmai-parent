package com.yangyun.llmai.rag.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.yangyun.llmai.common.web.BusinessException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** OpenAI 兼容向量化客户端：请求形状、维度懒探测、维度校验与错误提示。 */
class OpenAiEmbeddingClientTest {

  private HttpServer server;
  private final AtomicReference<String> requestBody = new AtomicReference<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private volatile int status = 200;
  private volatile String response = "{\"data\":[{\"embedding\":[0.1,0.2,0.3,0.4]}]}";

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/embeddings",
        exchange -> {
          requestBody.set(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  @Test
  @DisplayName("dimension=0 时以接口返回确定维度，并带上 Bearer 鉴权")
  void detectsDimensionAndSendsAuth() {
    OpenAiEmbeddingClient client = client(0, "secret");

    assertThat(client.dimension()).isEqualTo(4);
    assertThat(authorization.get()).isEqualTo("Bearer secret");
    assertThat(requestBody.get()).contains("\"model\":\"text-embedding-3-small\"");
    assertThat(requestBody.get()).contains("\"input\":");
  }

  @Test
  @DisplayName("批量向量化把多条文本一次提交（按 batchSize 分批）")
  void batchesInputs() {
    response = "{\"data\":[{\"embedding\":[1,0,0,0]},{\"embedding\":[0,1,0,0]}]}";
    OpenAiEmbeddingClient client = client(4, null);

    var vectors = client.embedAll(java.util.List.of("第一段", "第二段"));

    assertThat(vectors).hasSize(2);
    assertThat(vectors.get(0)).containsExactly(1f, 0f, 0f, 0f);
    assertThat(requestBody.get()).contains("第一段").contains("第二段");
    assertThat(authorization.get()).isNull();
  }

  @Test
  @DisplayName("返回维度与配置不一致时报可读错误（提示重建知识库）")
  void rejectsDimensionMismatch() {
    OpenAiEmbeddingClient client = client(8, null);

    assertThatThrownBy(() -> client.embed("文本"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("维度不一致")
        .hasMessageContaining("重建索引");
  }

  @Test
  @DisplayName("接口非 2xx 时抛业务异常，带状态码与模型提示")
  void reportsHttpFailure() {
    status = 401;
    response = "{\"error\":{\"message\":\"invalid api key\"}}";
    OpenAiEmbeddingClient client = client(0, "bad");

    assertThatThrownBy(() -> client.embed("文本"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("HTTP 401")
        .hasMessageContaining("api-key");
  }

  @Test
  @DisplayName("配置了 input_type 时透传给网关（NVIDIA 不对称模型必需）")
  void forwardsInputType() {
    OpenAiEmbeddingClient client =
        new OpenAiEmbeddingClient(
            new ObjectMapper(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
            "",
            "nvidia/nemotron-3.5-embed-1b",
            "passage",
            0,
            5,
            16);

    client.embed("员工手册");

    assertThat(requestBody.get()).contains("\"input_type\":\"passage\"");
  }

  @Test
  @DisplayName("未配置 input_type 时不传该字段（兼容 OpenAI/硅基流动）")
  void omitsInputTypeWhenBlank() {
    OpenAiEmbeddingClient client = client(0, null);

    client.embed("员工手册");

    assertThat(requestBody.get()).doesNotContain("input_type");
  }

  @Test
  @DisplayName("服务不可达时抛业务异常而不是空指针")
  void reportsConnectionFailure() {
    OpenAiEmbeddingClient client =
        new OpenAiEmbeddingClient(
            new ObjectMapper(), "http://127.0.0.1:1/v1", "", "text-embedding-3-small", 0, 2, 4);

    assertThatThrownBy(() -> client.embed("文本"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("向量化服务不可用");
  }

  private OpenAiEmbeddingClient client(int dimension, String apiKey) {
    return new OpenAiEmbeddingClient(
        new ObjectMapper(),
        "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
        apiKey,
        "text-embedding-3-small",
        dimension,
        5,
        16);
  }
}
