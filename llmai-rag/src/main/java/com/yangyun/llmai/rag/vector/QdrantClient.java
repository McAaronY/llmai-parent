package com.yangyun.llmai.rag.vector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.config.RagProperties;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Qdrant 向量库 REST 客户端（官方 HTTP API，不引入 SDK 依赖）。
 *
 * <p>为什么直接写 REST：Qdrant 的 Java SDK 会再带一套 gRPC/protobuf 依赖，而本平台只需要 「建集合 / 写点 / 检索 / 删点 /
 * 删集合」五个操作，REST + Jackson 已经足够， 换 Qdrant Cloud 也只改 {@code llm.rag.qdrant.base-url} + api-key。
 *
 * <p>兼容性：检索优先调用新版 {@code /points/query}（1.12+ 通用查询接口）， 若服务端返回 404 再回退到旧版 {@code
 * /points/search}，兼容老版本 Qdrant。
 */
public class QdrantClient {

  private static final Logger log = LoggerFactory.getLogger(QdrantClient.class);

  private final ObjectMapper objectMapper;
  private final HttpClient httpClient;
  private final String baseUrl;
  private final String apiKey;
  private final Duration timeout;
  private final boolean waitOnWrite;

  public QdrantClient(ObjectMapper objectMapper, RagProperties.Qdrant props) {
    if (props.getBaseUrl() == null || props.getBaseUrl().isBlank()) {
      throw new IllegalArgumentException("llm.rag.qdrant.base-url 不能为空");
    }
    this.objectMapper = objectMapper;
    this.baseUrl =
        props.getBaseUrl().endsWith("/")
            ? props.getBaseUrl().substring(0, props.getBaseUrl().length() - 1)
            : props.getBaseUrl();
    this.apiKey = props.getApiKey() == null ? "" : props.getApiKey().trim();
    this.timeout = Duration.ofSeconds(Math.max(2, props.getTimeoutSeconds()));
    this.waitOnWrite = props.isWaitOnWrite();
    this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    log.info("🔗 Qdrant 客户端就绪: baseUrl={} 鉴权={}", baseUrl, apiKey.isBlank() ? "关闭" : "开启");
  }

  // ==================== 健康 / 集合 ====================

  /** 连通性探测：能读到 collections 列表即视为可用 */
  public boolean healthy() {
    try {
      request("GET", "/collections", null);
      return true;
    } catch (Exception e) {
      log.warn("⚠️ Qdrant 连通性探测失败: baseUrl={} err={}", baseUrl, e.toString());
      return false;
    }
  }

  /** 集合是否存在 */
  public boolean collectionExists(String collection) {
    HttpResponse<String> response = rawRequest("GET", "/collections/" + path(collection), null);
    if (response.statusCode() == 404) {
      return false;
    }
    if (!isOk(response.statusCode())) {
      throw failure("读取集合信息失败", response);
    }
    return true;
  }

  /**
   * 确保集合存在且维度一致。
   *
   * <p>集合已存在但维度不同 → 直接报错，不做自动重建：重建会删掉整个知识库的向量，必须由管理员显式操作。
   */
  public void ensureCollection(String collection, int dimension) {
    HttpResponse<String> response = rawRequest("GET", "/collections/" + path(collection), null);
    if (response.statusCode() == 404) {
      ObjectNode body = objectMapper.createObjectNode();
      ObjectNode vectors = body.putObject("vectors");
      vectors.put("size", dimension);
      vectors.put("distance", "Cosine");
      request("PUT", "/collections/" + path(collection), body);
      log.info("📚 已创建 Qdrant 集合: {} dimension={}", collection, dimension);
      return;
    }
    if (!isOk(response.statusCode())) {
      throw failure("读取集合信息失败", response);
    }
    int existing = parseVectorSize(response.body(), collection);
    if (existing > 0 && existing != dimension) {
      throw BusinessException.serverError(
          "知识库集合 %s 现有维度 %d 与当前 embedding 维度 %d 不一致。切换向量模型后必须删除并重建知识库。"
              .formatted(collection, existing, dimension));
    }
  }

  /** 删除集合（不存在时静默成功） */
  public void deleteCollection(String collection) {
    HttpResponse<String> response = rawRequest("DELETE", "/collections/" + path(collection), null);
    if (response.statusCode() == 404) {
      return;
    }
    if (!isOk(response.statusCode())) {
      throw failure("删除集合失败", response);
    }
    log.info("🗑️ 已删除 Qdrant 集合: {}", collection);
  }

  /** 集合内点数（集合不存在返回 0） */
  public long count(String collection) {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("exact", true);
    HttpResponse<String> response =
        rawRequest("POST", "/collections/" + path(collection) + "/points/count", body);
    if (response.statusCode() == 404) {
      return 0;
    }
    if (!isOk(response.statusCode())) {
      throw failure("统计集合点数失败", response);
    }
    return parseJson(response.body()).path("result").path("count").asLong(0);
  }

  // ==================== 写入 / 删除 ====================

  /** 写入（覆盖）一批向量点 */
  public void upsert(String collection, List<VectorPoint> points) {
    if (points == null || points.isEmpty()) {
      return;
    }
    ObjectNode body = objectMapper.createObjectNode();
    ArrayNode array = body.putArray("points");
    for (VectorPoint point : points) {
      ObjectNode node = array.addObject();
      node.put("id", point.id());
      ArrayNode vector = node.putArray("vector");
      for (float v : point.vector()) {
        vector.add(v);
      }
      ObjectNode payload = node.putObject("payload");
      point.payload().forEach(payload::putPOJO);
    }
    request("PUT", "/collections/" + path(collection) + "/points" + waitQuery(), body);
  }

  /** 按文档ID删除该文档的所有切片 */
  public void deleteByDocId(String collection, long docId) {
    ObjectNode body = objectMapper.createObjectNode();
    ObjectNode filter = body.putObject("filter");
    ArrayNode must = filter.putArray("must");
    ObjectNode condition = must.addObject();
    condition.put("key", "doc_id");
    ObjectNode match = condition.putObject("match");
    match.put("value", docId);
    request("POST", "/collections/" + path(collection) + "/points/delete" + waitQuery(), body);
  }

  // ==================== 检索 ====================

  /** 向量检索 */
  public List<ScoredPoint> search(
      String collection, float[] vector, int limit, double scoreThreshold) {
    ObjectNode body = buildSearchBody(vector, limit, scoreThreshold);
    HttpResponse<String> response =
        rawRequest("POST", "/collections/" + path(collection) + "/points/query", body);
    if (response.statusCode() == 404) {
      // 兼容老版本 Qdrant：回退到经典 search 接口
      response = rawRequest("POST", "/collections/" + path(collection) + "/points/search", body);
    }
    if (response.statusCode() == 404) {
      // 集合还没建（知识库刚创建、尚未入库）：视为没有命中
      return List.of();
    }
    if (!isOk(response.statusCode())) {
      throw failure("向量检索失败", response);
    }
    JsonNode result = parseJson(response.body()).path("result");
    // /points/query 返回 {result:{points:[...]}}；/points/search 返回 {result:[...]}
    JsonNode points = result.isArray() ? result : result.path("points");
    List<ScoredPoint> hits = new ArrayList<>();
    if (points.isArray()) {
      for (JsonNode point : points) {
        Map<String, Object> payload = new LinkedHashMap<>();
        JsonNode payloadNode = point.path("payload");
        if (payloadNode.isObject()) {
          payloadNode
              .fields()
              .forEachRemaining(entry -> payload.put(entry.getKey(), jsonValue(entry.getValue())));
        }
        hits.add(
            new ScoredPoint(point.path("id").asText(""), point.path("score").asDouble(0), payload));
      }
    }
    return hits;
  }

  private ObjectNode buildSearchBody(float[] vector, int limit, double scoreThreshold) {
    ObjectNode body = objectMapper.createObjectNode();
    ArrayNode query = body.putArray("query");
    for (float v : vector) {
      query.add(v);
    }
    body.put("limit", Math.max(1, limit));
    body.put("with_payload", true);
    if (scoreThreshold > 0) {
      body.put("score_threshold", scoreThreshold);
    }
    return body;
  }

  // ==================== HTTP 基础设施 ====================

  /** 发请求并解析 JSON；非 2xx 抛业务异常 */
  private JsonNode request(String method, String path, ObjectNode body) {
    HttpResponse<String> response = rawRequest(method, path, body);
    if (!isOk(response.statusCode())) {
      throw failure(method + " " + path + " 失败", response);
    }
    return parseJson(response.body());
  }

  private HttpResponse<String> rawRequest(String method, String path, ObjectNode body) {
    HttpRequest.Builder builder =
        HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + path))
            .timeout(timeout)
            .header("Content-Type", "application/json");
    if (!apiKey.isBlank()) {
      builder.header("api-key", apiKey);
    }
    try {
      String json = body == null ? null : body.toString();
      builder.method(
          method,
          json == null
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
      return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw BusinessException.serverError("Qdrant 请求被中断：" + e.getMessage());
    } catch (Exception e) {
      throw BusinessException.serverError(
          "Qdrant 不可用（"
              + baseUrl
              + "）："
              + e.getClass().getSimpleName()
              + "。请确认向量库已启动并检查 llm.rag.qdrant.base-url。");
    }
  }

  private BusinessException failure(String action, HttpResponse<String> response) {
    return BusinessException.serverError(
        "Qdrant " + action + "：HTTP " + response.statusCode() + " " + shorten(response.body()));
  }

  private JsonNode parseJson(String body) {
    try {
      return objectMapper.readTree(body == null || body.isBlank() ? "{}" : body);
    } catch (Exception e) {
      throw BusinessException.serverError("Qdrant 返回非法 JSON：" + shorten(body));
    }
  }

  /** 从集合信息里解析向量维度（兼容命名向量 map 形式） */
  private int parseVectorSize(String body, String collection) {
    JsonNode vectors = parseJson(body).path("result").path("config").path("params").path("vectors");
    if (vectors.isObject() && vectors.has("size")) {
      return vectors.path("size").asInt(0);
    }
    if (vectors.isObject()) {
      var fields = vectors.fields();
      if (fields.hasNext()) {
        return fields.next().getValue().path("size").asInt(0);
      }
    }
    log.warn("⚠️ 未能解析集合 {} 的向量维度，跳过维度校验", collection);
    return 0;
  }

  private static Object jsonValue(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isNumber()) {
      return node.numberValue();
    }
    if (node.isBoolean()) {
      return node.booleanValue();
    }
    if (node.isTextual()) {
      return node.textValue();
    }
    return node.toString();
  }

  private String waitQuery() {
    return waitOnWrite ? "?wait=true" : "";
  }

  private static String path(String collection) {
    return URLEncoder.encode(collection, StandardCharsets.UTF_8);
  }

  private static boolean isOk(int status) {
    return status >= 200 && status < 300;
  }

  private static String shorten(String text) {
    if (text == null) {
      return "";
    }
    String oneLine = text.replace('\r', ' ').replace('\n', ' ').trim();
    return oneLine.length() <= 300 ? oneLine : oneLine.substring(0, 300) + "…";
  }

  /** 一个待写入的向量点 */
  public record VectorPoint(String id, float[] vector, Map<String, Object> payload) {}

  /** 一条检索命中 */
  public record ScoredPoint(String id, double score, Map<String, Object> payload) {}
}
