package com.yangyun.llmai.ai.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.EntityGuardProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 实体标识校验器：在工具执行前核实「实体是否真实存在」。
 *
 * <p>解决全局性问题：大模型调用带实体标识参数的工具时经常凭记忆编造（把「天奇股份」写成 002004， 实际该代码属于华邦健康），工具照常返回另一主体的数据，结论看似完整实则错误。
 *
 * <p>做法：按 {@link EntityGuardProperties} 配置，把可疑的实体值丢给查证工具（如 {@code
 * fuyao-meta__get_meta_tickers_search}）核实；查不到即判定为幻觉参数， 拒绝本次调用并要求模型改用查证工具。
 *
 * <p>设计要点：
 *
 * <ul>
 *   <li>只判「存在性」不判「名实一致」：后者需把用户原始问题透传到工具层，改动面大得多；
 *   <li>查证结果做短 TTL 内存缓存：同一轮对话里模型常反复校验同一批代码，避免重复打外部接口；
 *   <li>查证工具自身的调用不再递归校验，避免自我循环；
 *   <li>查证失败（超时 / 报错）一律放行：宁可漏校验，也不能因查证服务不可用而阻塞正常业务。
 * </ul>
 */
public class EntityValidator {

  private static final Logger log = LoggerFactory.getLogger(EntityValidator.class);

  /** 查证结果缓存有效期（毫秒）：只需覆盖一轮对话，避免长期占用内存 */
  private static final long CACHE_TTL_MILLIS = 5 * 60 * 1000L;

  /** 缓存条目上限，超出直接整体丢弃（校验缓存不是热点数据，不值得上 LRU） */
  private static final int CACHE_MAX_ENTRIES = 500;

  private final EntityGuardProperties properties;
  private final ToolFactory toolFactory;
  private final ObjectMapper objectMapper;

  /** key = 查证工具名 + "|" + 实体值，value = 是否查到 */
  private final Map<String, CacheEntry> existCache = new java.util.concurrent.ConcurrentHashMap<>();

  public EntityValidator(
      EntityGuardProperties properties, ToolFactory toolFactory, ObjectMapper objectMapper) {
    this.properties = properties;
    this.toolFactory = toolFactory;
    this.objectMapper = objectMapper;
  }

  /**
   * 校验一次工具调用的实体参数。
   *
   * @param toolName 待执行的工具名
   * @param args 工具参数
   * @return 校验结论；通过时 {@link EntityCheck#passed()} 为 true
   */
  public EntityCheck check(String toolName, Map<String, Object> args) {
    if (!properties.isEnabled() || args == null || args.isEmpty()) {
      return EntityCheck.pass();
    }
    EntityGuardProperties.Resolver resolver = matchResolver(toolName);
    if (resolver == null) {
      return EntityCheck.pass();
    }
    // 查证工具自身不校验，避免递归
    if (resolver.getResolverTool() != null && resolver.getResolverTool().equals(toolName)) {
      return EntityCheck.pass();
    }
    for (String argName : resolver.getEntityArgs()) {
      EntityCheck check = checkOneArg(toolName, resolver, argName, args);
      if (!check.passed()) {
        return check;
      }
    }
    return EntityCheck.pass();
  }

  /** 校验单个实体参数，命中问题时返回带提示的拒绝结论。 */
  private EntityCheck checkOneArg(
      String toolName,
      EntityGuardProperties.Resolver resolver,
      String argName,
      Map<String, Object> args) {
    Object rawValue = findValueIgnoreCase(args, argName);
    if (rawValue == null) {
      return EntityCheck.pass();
    }
    for (String value : splitValues(rawValue)) {
      if (value.isBlank()) {
        continue;
      }
      if (!entityExists(resolver, value)) {
        log.warn(
            "🛡️ 实体校验拦截: tool={}, arg={}, value={} 在查证工具 {} 中查无此实体",
            toolName,
            argName,
            value,
            resolver.getResolverTool());
        return EntityCheck.reject(
            "实体校验未通过："
                + argName
                + "="
                + value
                + " 在 "
                + resolver.getResolverTool()
                + " 中查不到该实体。请勿凭记忆填写实体标识，"
                + "先调用 "
                + resolver.getResolverTool()
                + " 按名称查到真实标识后再调用本工具。");
      }
    }
    return EntityCheck.pass();
  }

  /** 找到命中的校验规则；没有则返回 null。 */
  private EntityGuardProperties.Resolver matchResolver(String toolName) {
    for (EntityGuardProperties.Resolver resolver : properties.getResolvers()) {
      if (resolver.getResolverTool() == null || resolver.getResolverTool().isBlank()) {
        continue;
      }
      if (resolver.getEntityArgs() == null || resolver.getEntityArgs().isEmpty()) {
        continue;
      }
      if (matchesAnyTool(resolver.getMatchTools(), toolName)) {
        return resolver;
      }
    }
    return null;
  }

  /** 工具名是否命中 match-tools 中任一条目（尾部 * 按前缀匹配，其余全等，大小写不敏感）。 */
  private static boolean matchesAnyTool(List<String> patterns, String toolName) {
    if (patterns == null || patterns.isEmpty() || toolName == null) {
      return false;
    }
    String lowerTool = toolName.toLowerCase(Locale.ROOT);
    for (String pattern : patterns) {
      if (pattern == null || pattern.isBlank()) {
        continue;
      }
      String p = pattern.trim().toLowerCase(Locale.ROOT);
      if (p.endsWith("*")) {
        if (lowerTool.startsWith(p.substring(0, p.length() - 1))) {
          return true;
        }
      } else if (p.equals(lowerTool)) {
        return true;
      }
    }
    return false;
  }

  /** 参数名大小写不敏感取值（模型偶尔会把字段名大小写写错）。 */
  private static Object findValueIgnoreCase(Map<String, Object> args, String argName) {
    Object direct = args.get(argName);
    if (direct != null) {
      return direct;
    }
    for (Map.Entry<String, Object> entry : args.entrySet()) {
      if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(argName)) {
        return entry.getValue();
      }
    }
    return null;
  }

  /**
   * 把参数值拆成待查证的实体列表。
   *
   * <p>{@code thscodes} 这类复数字段允许模型传数组或逗号分隔字符串，两种都要能校验。
   */
  private static List<String> splitValues(Object rawValue) {
    if (rawValue instanceof List<?> list) {
      return list.stream().map(String::valueOf).toList();
    }
    String text = String.valueOf(rawValue);
    if (text.contains(",")) {
      return java.util.Arrays.stream(text.split(",")).map(String::trim).toList();
    }
    return List.of(text.trim());
  }

  /** 实体是否存在（带缓存）。查证过程出错时放行，避免查证服务故障拖垮正常业务。 */
  private boolean entityExists(EntityGuardProperties.Resolver resolver, String value) {
    String cacheKey = resolver.getResolverTool() + "|" + value;
    CacheEntry cached = existCache.get(cacheKey);
    if (cached != null && !cached.isExpired()) {
      return cached.exists;
    }
    boolean exists = queryResolver(resolver, value);
    putCache(cacheKey, exists);
    return exists;
  }

  /** 调查证工具并解析结果；任何异常都按「存在」处理（放行）。 */
  private boolean queryResolver(EntityGuardProperties.Resolver resolver, String value) {
    try {
      Map<String, Object> queryArgs =
          new java.util.HashMap<>(Map.of(resolver.getResolverArg(), value));
      String result = toolFactory.invoke(resolver.getResolverTool(), toJson(queryArgs));
      return parseHasResult(result);
    } catch (Exception e) {
      log.warn(
          "🛡️ 实体查证失败，放行本次调用: tool={}, value={}, 原因={}",
          resolver.getResolverTool(),
          value,
          e.getMessage());
      return true;
    }
  }

  /**
   * 判断查证结果里是否真的有命中项。
   *
   * <p>MCP 工具统一返回 {@code {"code":0,"data":{"item":[...]}}} 这类结构，不同数据源字段名不一，
   * 因此按「递归找第一个非空数组且元素非空」判定，避免绑定某一个字段名。
   */
  private boolean parseHasResult(String result) {
    if (result == null || result.isBlank()) {
      return false;
    }
    try {
      JsonNode root = objectMapper.readTree(result);
      return hasNonEmptyArray(root, 0);
    } catch (Exception e) {
      // 非 JSON 结果无法判定，保守放行
      log.debug("🛡️ 实体查证结果非 JSON，放行: {}", e.getMessage());
      return true;
    }
  }

  /** 递归查找非空数组（深度受限，防御异常结构导致的深递归）。 */
  private boolean hasNonEmptyArray(JsonNode node, int depth) {
    if (node == null || depth > 6) {
      return false;
    }
    if (node.isArray()) {
      return !node.isEmpty();
    }
    if (node.isObject()) {
      var fields = node.fields();
      while (fields.hasNext()) {
        if (hasNonEmptyArray(fields.next().getValue(), depth + 1)) {
          return true;
        }
      }
    }
    return false;
  }

  private String toJson(Map<String, Object> args) {
    try {
      return objectMapper.writeValueAsString(args);
    } catch (Exception e) {
      throw new IllegalArgumentException("实体查证参数序列化失败: " + e.getMessage(), e);
    }
  }

  private void putCache(String key, boolean exists) {
    if (existCache.size() >= CACHE_MAX_ENTRIES) {
      existCache.clear();
    }
    existCache.put(key, new CacheEntry(exists, System.currentTimeMillis() + CACHE_TTL_MILLIS));
  }

  /** 校验结论。 */
  public record EntityCheck(boolean passed, String reason) {

    static EntityCheck pass() {
      return new EntityCheck(true, null);
    }

    static EntityCheck reject(String reason) {
      return new EntityCheck(false, reason);
    }
  }

  /** 缓存条目。 */
  private record CacheEntry(boolean exists, long expireAt) {

    boolean isExpired() {
      return System.currentTimeMillis() > expireAt;
    }
  }
}
