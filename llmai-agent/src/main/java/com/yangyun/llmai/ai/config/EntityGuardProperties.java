package com.yangyun.llmai.ai.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 实体标识校验配置，前缀 {@code llm.entity-guard}：
 *
 * <pre>
 * llm:
 *   entity-guard:
 *     enabled: true
 *     resolvers:
 *       - match-tools: "fuyao-*__*"
 *         entity-args: [thscode, thscodes]
 *         resolver-tool: fuyao-meta__get_meta_tickers_search
 *         resolver-arg: q
 * </pre>
 *
 * <p>为什么要校验：大模型在调用「需要精确实体标识」的工具时，经常凭记忆编造代码 / 编号 （例如把「天奇股份」写成
 * 002004，实际是华邦健康）。这类错误参数一旦发出去，工具会返回另一只股票的数据， 结论看起来完整却是错的。本配置让工具执行前先向「查证工具」核实该实体是否存在，
 * 查不到就直接拒绝本次调用并要求模型改用查证工具， 从机制上挡住幻觉参数。
 *
 * <p>设计取舍：只校验「实体是否存在」，不校验「实体名称是否与用户问的一致」—— 后者需要把用户原始问题透传进工具层，改动面大得多。 存在性校验已能拦住绝大多数凭空编造。
 */
@ConfigurationProperties(prefix = "llm.entity-guard")
public class EntityGuardProperties {

  /** 总开关，false 时不做任何实体校验 */
  private boolean enabled = true;

  /** 校验规则列表，按声明顺序匹配，命中第一条即生效 */
  private List<Resolver> resolvers = new ArrayList<>();

  /** 单条校验规则：哪些工具的哪些参数需要用哪个查证工具核实。 */
  public static class Resolver {

    /** 需要校验的工具名，支持尾部 {@code *} 前缀匹配（与 exclude-tools 语义一致） */
    private List<String> matchTools = new ArrayList<>();

    /** 视为实体标识的参数名（大小写不敏感） */
    private List<String> entityArgs = new ArrayList<>();

    /** 查证工具名：用它去核实实体是否真实存在 */
    private String resolverTool;

    /** 查证工具里承载「被查值」的参数名 */
    private String resolverArg = "q";

    public List<String> getMatchTools() {
      return matchTools;
    }

    public void setMatchTools(List<String> matchTools) {
      this.matchTools = matchTools;
    }

    public List<String> getEntityArgs() {
      return entityArgs;
    }

    public void setEntityArgs(List<String> entityArgs) {
      this.entityArgs = entityArgs;
    }

    public String getResolverTool() {
      return resolverTool;
    }

    public void setResolverTool(String resolverTool) {
      this.resolverTool = resolverTool;
    }

    public String getResolverArg() {
      return resolverArg;
    }

    public void setResolverArg(String resolverArg) {
      this.resolverArg = resolverArg;
    }
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public List<Resolver> getResolvers() {
    return resolvers;
  }

  public void setResolvers(List<Resolver> resolvers) {
    this.resolvers = resolvers;
  }
}
