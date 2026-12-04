package com.yangyun.llmai.rag.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yangyun.llmai.common.web.BusinessException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenAI 兼容的向量化客户端（{@code POST {base-url}/embeddings}）。
 *
 * <p>兼容 OpenAI、硅基流动、通义千问、Ollama（{@code /v1}）等所有 OpenAI 兼容网关， 换供应商只改 {@code llm.rag.embedding.*}
 * 配置，不动代码。
 *
 * <p>请求体：{@code {"model":"...","input":["文本1","文本2"]}}； 响应：{@code {"data":[{"embedding":[...]},
 * ...]}}。
 *
 * <p>维度约定：配置 {@code dimension=0} 时以接口第一次返回为准（懒探测），配置正数时强校验， 不一致直接报错——维度不一致写进 Qdrant 会污染整个集合。
 */
public final class OpenAiEmbeddingClient implements EmbeddingClient {

  private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingClient.class);

  /** 懒探测维度用的探针文本 */
  private static final String PROBE_TEXT = "dimension probe";

  private final ObjectMapper objectMapper;
  private final HttpClient httpClient;
  private final String baseUrl;
  private final String apiKey;
  private final String model;

  /** 透传给网关的 input_type（NVIDIA 不对称模型必须传 passage/query）；留空则不传 */
  private final String inputType;

  private final int batchSize;
  private final Duration requestTimeout;

  /** 期望维度；0 = 由接口返回值决定 */
  private volatile int dimension;

  public OpenAiEmbeddingClient(
      ObjectMapper objectMapper,
      String baseUrl,
      String apiKey,
      String model,
      int dimension,
      int timeoutSeconds,
      int batchSize) {
    this(objectMapper, baseUrl, apiKey, model, "", dimension, timeoutSeconds, batchSize);
  }

  public OpenAiEmbeddingClient(
      ObjectMapper objectMapper,
      String baseUrl,
      String apiKey,
      String model,
      String inputType,
      int dimension,
      int timeoutSeconds,
      int batchSize) {
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException("llm.rag.embedding.base-url 不能为空");
    }
    if (model == null || model.isBlank()) {
      throw new IllegalArgumentException("llm.rag.embedding.model 不能为空");
    }
    this.objectMapper = objectMapper;
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey == null ? "" : apiKey.trim();
    this.model = model;
    this.inputType = inputType == null ? "" : inputType.trim();
    this.dimension = Math.max(0, dimension);
    this.batchSize = Math.max(1, batchSize);
    this.httpClient =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
            .build();
    this.requestTimeout = Duration.ofSeconds(Math.max(5, timeoutSeconds));
  }

  @Override
  public float[] embed(String text) {
    List<float[]> result = embedAll(List.of(text == null ? "" : text));
    return result.get(0);
  }

  @Override
  public List<float[]> embedAll(List<String> texts) {
    List<float[]> vectors = new ArrayList<>(texts.size());
    for (int from = 0; from < texts.size(); from += batchSize) {
      int to = Math.min(texts.size(), from + batchSize);
      vectors.addAll(requestVectors(texts.subList(from, to)));
    }
    return vectors;
  }

  /** 真正发一次 HTTP，返回这一批的向量 */
  private List<float[]> requestVectors(List<String> texts) {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("model", model);
    if (!inputType.isBlank()) {
      // NVIDIA 不对称嵌入模型必须显式传 input_type，否则网关返回 422
      body.put("input_type", inputType);
    }
    ArrayNode input = body.putArray("input");
    texts.forEach(input::add);

    HttpRequest.Builder builder =
        HttpRequest.newBuilder()
            .uri(URI.create(baseUrl + "/embeddings"))
            .timeout(requestTimeout)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
    if (!apiKey.isBlank()) {
      builder.header("Authorization", "Bearer " + apiKey);
    }

    HttpResponse<String> response;
    try {
      response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw BusinessException.serverError("向量化请求被中断：" + e.getMessage());
    } catch (Exception e) {
      throw BusinessException.serverError(
          "向量化服务不可用（"
              + baseUrl
              + "）："
              + shorten(e.toString())
              + "。请检查 llm.rag.embedding.base-url 与网络。");
    }

    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw BusinessException.serverError(
          "向量化接口返回 HTTP "
              + response.statusCode()
              + "："
              + shorten(response.body())
              + "。请检查 llm.rag.embedding.model 与 api-key。");
    }

    JsonNode root;
    try {
      root = objectMapper.readTree(response.body());
    } catch (Exception e) {
      throw BusinessException.serverError("向量化接口返回非法 JSON：" + shorten(response.body()));
    }
    JsonNode data = root.path("data");
    if (!data.isArray() || data.isEmpty()) {
      throw BusinessException.serverError("向量化接口未返回 data.embedding：" + shorten(response.body()));
    }

    List<float[]> vectors = new ArrayList<>(texts.size());
    for (int i = 0; i < texts.size(); i++) {
      JsonNode item = data.path(i).path("embedding");
      if (!item.isArray() || item.isEmpty()) {
        throw BusinessException.serverError("向量化接口第 " + i + " 条缺少 embedding");
      }
      float[] vector = new float[item.size()];
      for (int j = 0; j < item.size(); j++) {
        vector[j] = (float) item.get(j).asDouble();
      }
      vectors.add(applyDimension(vector));
    }
    return vectors;
  }

  /** 维度校验：期望 0 时以返回值确定，正数时不一致直接失败 */
  private float[] applyDimension(float[] vector) {
    if (dimension == 0) {
      synchronized (this) {
        if (dimension == 0) {
          dimension = vector.length;
          log.info("📐 向量维度已确定: model={} dimension={}", model, dimension);
        }
      }
    }
    if (vector.length != dimension) {
      throw BusinessException.serverError(
          "向量维度不一致：模型 %s 返回 %d 维，知识库按 %d 维建立。切换 embedding 模型必须新建知识库重建索引。"
              .formatted(model, vector.length, dimension));
    }
    return vector;
  }

  @Override
  public int dimension() {
    if (dimension == 0) {
      // 懒探测：建集合前必须先知道维度
      embed(PROBE_TEXT);
    }
    return dimension;
  }

  @Override
  public String modelName() {
    return model;
  }

  @Override
  public String type() {
    return "openai";
  }

  private static String shorten(String text) {
    if (text == null) {
      return "";
    }
    String oneLine = text.replace('\r', ' ').replace('\n', ' ').trim();
    return oneLine.length() <= 300 ? oneLine : oneLine.substring(0, 300) + "…";
  }
}
