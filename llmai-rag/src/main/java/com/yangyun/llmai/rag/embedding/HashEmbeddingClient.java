package com.yangyun.llmai.rag.embedding;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地哈希向量实现（feature hashing），<b>不依赖任何外部服务</b>。
 *
 * <p>用途：
 *
 * <ul>
 *   <li>开发/测试环境没有 embedding 额度时，仍能跑通「入库 → 检索 → 拼 prompt」全链路；
 *   <li>单测里作为确定性向量源（同一段文本永远得到同一个向量）。
 * </ul>
 *
 * <p>实现方式：英文/数字按词切分、中文按「单字 + 相邻二字」切分，每个 token 哈希到固定维度后累加， 最后做 L2 归一化。共享 token 越多，余弦相似度越高——本质是词面匹配，
 * <b>没有语义泛化能力</b>，生产环境请把 {@code llm.rag.embedding.type} 配成 {@code openai}。
 */
public final class HashEmbeddingClient implements EmbeddingClient {

  /** 默认维度 */
  public static final int DEFAULT_DIMENSION = 512;

  private static final Pattern LATIN_WORD = Pattern.compile("[a-z0-9_]+");
  private static final Pattern CJK_CHAR = Pattern.compile("[\\u4e00-\\u9fff]");

  private final int dimension;

  public HashEmbeddingClient() {
    this(DEFAULT_DIMENSION);
  }

  public HashEmbeddingClient(int dimension) {
    if (dimension <= 0) {
      throw new IllegalArgumentException("HashEmbeddingClient 维度必须大于 0: " + dimension);
    }
    this.dimension = dimension;
  }

  @Override
  public float[] embed(String text) {
    float[] vector = new float[dimension];
    List<String> tokens = tokenize(text);
    for (String token : tokens) {
      int slot = Math.floorMod(token.hashCode(), dimension);
      vector[slot] += 1.0f;
    }
    normalize(vector);
    return vector;
  }

  @Override
  public List<float[]> embedAll(List<String> texts) {
    List<float[]> result = new ArrayList<>(texts.size());
    for (String text : texts) {
      result.add(embed(text));
    }
    return result;
  }

  @Override
  public int dimension() {
    return dimension;
  }

  @Override
  public String modelName() {
    return "local-hash-" + dimension;
  }

  @Override
  public String type() {
    return "local";
  }

  /** 切词：英文/数字整词 + 中文单字 + 中文相邻二字 */
  static List<String> tokenize(String text) {
    List<String> tokens = new ArrayList<>();
    if (text == null || text.isBlank()) {
      return tokens;
    }
    String lower = text.toLowerCase(Locale.ROOT);
    Matcher matcher = LATIN_WORD.matcher(lower);
    while (matcher.find()) {
      tokens.add(matcher.group());
    }
    Matcher cjk = CJK_CHAR.matcher(lower);
    StringBuilder chars = new StringBuilder();
    while (cjk.find()) {
      chars.append(cjk.group());
    }
    String han = chars.toString();
    for (int i = 0; i < han.length(); i++) {
      tokens.add(String.valueOf(han.charAt(i)));
      if (i + 1 < han.length()) {
        tokens.add(han.substring(i, i + 2));
      }
    }
    return tokens;
  }

  /** 原地 L2 归一化（零向量保持零） */
  static void normalize(float[] vector) {
    double sum = 0;
    for (float v : vector) {
      sum += v * v;
    }
    if (sum <= 0) {
      return;
    }
    float norm = (float) Math.sqrt(sum);
    for (int i = 0; i < vector.length; i++) {
      vector[i] /= norm;
    }
  }
}
