package com.yangyun.llmai.ai.mcp;

/**
 * MCP 工具调用异常（管理端「函数调试」等场景使用）。
 *
 * <p>把底层 SDK 异常归一化成三种语义，便于 Web 层直接映射业务码：
 *
 * <ul>
 *   <li>{@link Reason#NOT_CONNECTED} —— server 未连接（业务上等价于「先重连再调用」）
 *   <li>{@link Reason#TOOL_NOT_FOUND} —— 工具名不在该 server 的工具集合内（白名单校验失败）
 *   <li>{@link Reason#TIMEOUT} —— 调用超过配置的 requestTimeoutMs
 *   <li>{@link Reason#FAILURE} —— 其他远端/传输失败
 * </ul>
 *
 * <p>注意：message 只做人类可读提示，禁止把鉴权头、apiKey 等敏感信息拼进去。
 */
public class McpToolCallException extends RuntimeException {

  /** 失败语义。 */
  public enum Reason {
    /** server 未连接 */
    NOT_CONNECTED,
    /** 工具不在白名单（未在该 server 声明） */
    TOOL_NOT_FOUND,
    /** 调用超时 */
    TIMEOUT,
    /** 其他失败 */
    FAILURE
  }

  private final Reason reason;

  public McpToolCallException(Reason reason, String message, Throwable cause) {
    super(message, cause);
    this.reason = reason;
  }

  public Reason getReason() {
    return reason;
  }
}
