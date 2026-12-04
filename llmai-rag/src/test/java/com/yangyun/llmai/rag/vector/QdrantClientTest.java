package com.yangyun.llmai.rag.vector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.config.RagProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Qdrant REST 客户端：请求形状、响应解析、老版本接口回退与失败路径。 */
class QdrantClientTest {

  private HttpServer server;
  private final Map<String, StubResponse> routes = new ConcurrentHashMap<>();
  private final List<Recorded> recorded = new ArrayList<>();
  private QdrantClient client;

  private record StubResponse(int status, String body) {}

  private record Recorded(String method, String path, String query, String body) {}

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String body =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String method = exchange.getRequestMethod();
          String path = exchange.getRequestURI().getPath();
          String query = exchange.getRequestURI().getQuery();
          recorded.add(new Recorded(method, path, query, body));
          StubResponse response = routes.get(method + " " + path);
          if (response == null) {
            response = new StubResponse(404, "{\"status\":{\"error\":\"Not found\"}}");
          }
          byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(response.status(), bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();

    RagProperties.Qdrant props = new RagProperties.Qdrant();
    props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
    props.setTimeoutSeconds(5);
    props.setWaitOnWrite(true);
    client = new QdrantClient(new ObjectMapper(), props);
  }

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop(0);
      server = null;
    }
  }

  @Test
  @DisplayName("集合不存在时按维度创建（Cosine）")
  void createsCollectionWhenMissing() {
    routes.put("PUT /collections/llmai_kb_demo", new StubResponse(200, "{\"result\":true}"));

    client.ensureCollection("llmai_kb_demo", 128);

    Recorded put = lastOf("PUT");
    assertThat(put.path()).isEqualTo("/collections/llmai_kb_demo");
    assertThat(put.body()).contains("\"size\":128").contains("Cosine");
  }

  @Test
  @DisplayName("集合已存在且维度一致时不重复创建")
  void skipsCreateWhenDimensionMatches() {
    routes.put(
        "GET /collections/llmai_kb_demo",
        new StubResponse(
            200, "{\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":128}}}}}"));
    routes.put("PUT /collections/llmai_kb_demo", new StubResponse(200, "{\"result\":true}"));

    client.ensureCollection("llmai_kb_demo", 128);

    assertThat(recorded).noneMatch(r -> "PUT".equals(r.method()));
  }

  @Test
  @DisplayName("维度不一致直接报错，不自动重建（防误删向量）")
  void rejectsDimensionMismatch() {
    routes.put(
        "GET /collections/llmai_kb_demo",
        new StubResponse(
            200, "{\"result\":{\"config\":{\"params\":{\"vectors\":{\"size\":768}}}}}"));
    routes.put("PUT /collections/llmai_kb_demo", new StubResponse(200, "{\"result\":true}"));

    assertThatThrownBy(() -> client.ensureCollection("llmai_kb_demo", 128))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("768")
        .hasMessageContaining("128");
    assertThat(recorded).noneMatch(r -> "PUT".equals(r.method()));
  }

  @Test
  @DisplayName("写入点带 payload，并等待 Qdrant 确认")
  void upsertSendsPoints() {
    routes.put("PUT /collections/llmai_kb_demo/points", new StubResponse(200, "{\"result\":{}}"));

    client.upsert(
        "llmai_kb_demo",
        List.of(
            new QdrantClient.VectorPoint(
                "p1",
                new float[] {0.1f, 0.2f},
                Map.of("doc_id", 5, "content", "年假 10 天", "chunk_index", 0))));

    Recorded put = lastOf("PUT");
    assertThat(put.path()).isEqualTo("/collections/llmai_kb_demo/points");
    assertThat(put.query()).isEqualTo("wait=true");
    assertThat(put.body()).contains("\"id\":\"p1\"").contains("\"doc_id\":5").contains("年假 10 天");
  }

  @Test
  @DisplayName("检索优先用新版 /points/query，并解析嵌套 result.points")
  void searchParsesQueryApi() {
    routes.put(
        "POST /collections/llmai_kb_demo/points/query",
        new StubResponse(
            200,
            "{\"result\":{\"points\":[{\"id\":\"p1\",\"score\":0.88,"
                + "\"payload\":{\"doc_id\":5,\"title\":\"制度\",\"chunk_index\":1,\"content\":\"年假 10 天\"}}]}}"));

    List<QdrantClient.ScoredPoint> hits =
        client.search("llmai_kb_demo", new float[] {0.1f, 0.2f}, 3, 0.0);

    assertThat(hits).hasSize(1);
    assertThat(hits.get(0).score()).isEqualTo(0.88);
    assertThat(hits.get(0).payload())
        .containsEntry("title", "制度")
        .containsEntry("content", "年假 10 天");
    // 请求体带 limit / with_payload / query 向量
    Recorded query = lastOf("POST");
    assertThat(query.body()).contains("\"limit\":3").contains("\"with_payload\":true");
  }

  @Test
  @DisplayName("新版接口 404 时回退到 /points/search（兼容老版本 Qdrant）")
  void searchFallsBackToLegacySearch() {
    routes.put(
        "POST /collections/llmai_kb_demo/points/search",
        new StubResponse(
            200,
            "{\"result\":[{\"id\":\"p2\",\"score\":0.75,"
                + "\"payload\":{\"content\":\"旧接口命中\"}}]}"));

    List<QdrantClient.ScoredPoint> hits =
        client.search("llmai_kb_demo", new float[] {0.1f, 0.2f}, 2, 0.0);

    assertThat(hits).hasSize(1);
    assertThat(hits.get(0).id()).isEqualTo("p2");
    assertThat(hits.get(0).payload()).containsEntry("content", "旧接口命中");
  }

  @Test
  @DisplayName("集合不存在（两个接口都 404）时检索返回空，不报错")
  void searchReturnsEmptyWhenCollectionMissing() {
    assertThat(client.search("llmai_kb_missing", new float[] {0.1f}, 3, 0.0)).isEmpty();
  }

  @Test
  @DisplayName("按文档ID删点：filter.must.key=doc_id")
  void deleteByDocIdSendsFilter() {
    routes.put(
        "POST /collections/llmai_kb_demo/points/delete", new StubResponse(200, "{\"result\":{}}"));

    client.deleteByDocId("llmai_kb_demo", 42L);

    Recorded delete = lastOf("POST");
    assertThat(delete.body()).contains("\"key\":\"doc_id\"").contains("\"value\":42");
  }

  @Test
  @DisplayName("统计点数解析 result.count")
  void countParsesResult() {
    routes.put(
        "POST /collections/llmai_kb_demo/points/count",
        new StubResponse(200, "{\"result\":{\"count\":7}}"));

    assertThat(client.count("llmai_kb_demo")).isEqualTo(7);
  }

  @Test
  @DisplayName("连通性探测：服务在线 true，端口关掉 false")
  void healthCheck() {
    routes.put("GET /collections", new StubResponse(200, "{\"result\":{\"collections\":[]}}"));
    assertThat(client.healthy()).isTrue();

    server.stop(0);
    server = null; // 已手动关闭，tearDown 不再重复 stop
    assertThat(client.healthy()).isFalse();
  }

  private Recorded lastOf(String method) {
    List<Recorded> matched = recorded.stream().filter(r -> method.equals(r.method())).toList();
    assertThat(matched).as("没有任何 %s 请求", method).isNotEmpty();
    return matched.getLast();
  }
}
