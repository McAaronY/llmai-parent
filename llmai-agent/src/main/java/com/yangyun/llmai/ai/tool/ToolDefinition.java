package com.yangyun.llmai.ai.tool;

import java.util.List;
import java.util.Map;

/** 统一的工具定义：元数据 + 执行处理器 + 同步/异步标记。 */
public class ToolDefinition {

  private final ToolMeta meta;
  private final ToolHandler handler;

  /** true=同步执行；false=异步执行（线程池），默认异步 */
  private final boolean sync;

  /** 工具执行位置：BACKEND（默认）由后端 Java 反射调用，FRONTEND 透传给前端执行 */
  private final ToolExecutor executor;

  /** 结果是否允许进 functionCall 缓存（有副作用的工具设 false） */
  private final boolean cacheable;

  /** 是否允许浏览器 Agent 通过 /api/browser-agent 暴露与执行，默认 false */
  private final boolean browserCallable;

  private ToolDefinition(
      ToolMeta meta,
      ToolHandler handler,
      boolean sync,
      ToolExecutor executor,
      boolean cacheable,
      boolean browserCallable) {
    this.meta = meta;
    this.handler = handler;
    this.sync = sync;
    this.executor = executor == null ? ToolExecutor.BACKEND : executor;
    this.cacheable = cacheable;
    this.browserCallable = browserCallable;
  }

  public static Builder builder(String name, String description) {
    return new Builder(name, description);
  }

  public ToolMeta meta() {
    return meta;
  }

  public ToolHandler handler() {
    return handler;
  }

  public boolean isSync() {
    return sync;
  }

  public ToolExecutor executor() {
    return executor;
  }

  /** 结果能否进 functionCall 缓存 */
  public boolean isCacheable() {
    return cacheable;
  }

  /** 是否对浏览器 Agent 可见、可由浏览器 Agent 执行 */
  public boolean isBrowserCallable() {
    return browserCallable;
  }

  public String name() {
    return meta.funcName();
  }

  public static class Builder {
    private final String name;
    private final String description;
    private Map<String, Object> parametersSchema = Map.of();
    private List<String> allowedAgents = List.of(); // 空 = 全局工具
    private boolean sync = false;
    private ToolExecutor executor = ToolExecutor.BACKEND;
    private boolean cacheable = true;
    private boolean browserCallable = false;
    private ToolHandler handler;

    private Builder(String name, String description) {
      this.name = name;
      this.description = description;
    }

    /** JSON Schema 字符串形式 */
    public Builder schemaJson(String schemaJson) {
      try {
        @SuppressWarnings("unchecked")
        Map<String, Object> map =
            new com.fasterxml.jackson.databind.ObjectMapper().readValue(schemaJson, Map.class);
        this.parametersSchema = map;
      } catch (Exception e) {
        throw new IllegalArgumentException("非法的工具 Schema JSON: " + name, e);
      }
      return this;
    }

    public Builder schema(Map<String, Object> parametersSchema) {
      this.parametersSchema = parametersSchema == null ? Map.of() : parametersSchema;
      return this;
    }

    public Builder allowedAgents(List<String> allowedAgents) {
      this.allowedAgents = allowedAgents == null ? List.of() : List.copyOf(allowedAgents);
      return this;
    }

    public Builder allowedAgents(String... allowedAgents) {
      return allowedAgents(java.util.Arrays.asList(allowedAgents));
    }

    public Builder sync(boolean sync) {
      this.sync = sync;
      return this;
    }

    /** 设置执行位置（BACKEND / FRONTEND），不区分大小写 */
    public Builder executor(ToolExecutor executor) {
      this.executor = executor == null ? ToolExecutor.BACKEND : executor;
      return this;
    }

    /** 字符串形式（从 yml / 注解读取） */
    public Builder executor(String executor) {
      return executor(ToolExecutor.from(executor));
    }

    public Builder handler(ToolHandler handler) {
      this.handler = handler;
      return this;
    }

    /** 结果是否允许进 functionCall 缓存（有副作用的工具传 false） */
    public Builder cacheable(boolean cacheable) {
      this.cacheable = cacheable;
      return this;
    }

    /** 是否允许浏览器 Agent 暴露与执行；默认 false，必须显式开启 */
    public Builder browserCallable(boolean browserCallable) {
      this.browserCallable = browserCallable;
      return this;
    }

    public ToolDefinition build() {
      if (handler == null && executor == ToolExecutor.BACKEND) {
        throw new IllegalStateException("工具 " + name + " 缺少 handler");
      }
      return new ToolDefinition(
          new ToolMeta(name, description, parametersSchema, allowedAgents, executor),
          handler,
          sync,
          executor,
          cacheable,
          browserCallable);
    }
  }
}
