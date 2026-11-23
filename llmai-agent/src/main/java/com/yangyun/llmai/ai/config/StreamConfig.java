package com.yangyun.llmai.ai.config;

/** 流式响应配置：{@code llm.stream.*} */
public class StreamConfig {
  /** 总开关：是否启用流式响应（SSE） */
  private boolean enabled = true;

  /** 探测失败时自动降级到非流式 */
  private boolean autoFallback = true;

  /** 探测超时（秒） */
  private int probeTimeoutSeconds = 5;

  /** 增量解析工具调用（流式时实时检测 tool_calls） */
  private boolean incrementalParse = true;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public boolean isAutoFallback() {
    return autoFallback;
  }

  public void setAutoFallback(boolean autoFallback) {
    this.autoFallback = autoFallback;
  }

  public int getProbeTimeoutSeconds() {
    return probeTimeoutSeconds;
  }

  public void setProbeTimeoutSeconds(int probeTimeoutSeconds) {
    this.probeTimeoutSeconds = probeTimeoutSeconds;
  }

  public boolean isIncrementalParse() {
    return incrementalParse;
  }

  public void setIncrementalParse(boolean incrementalParse) {
    this.incrementalParse = incrementalParse;
  }
}
