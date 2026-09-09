package com.yangyun.llmai.common.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一 HTTP 响应体。
 *
 * <p>所有 REST 接口（除 WebSocket、文件下载、SSE 等流式协议外）都必须返回本类型，
 * 序列化后字段顺序固定为 {@code code} → {@code message} → {@code data}：</p>
 *
 * <pre>
 * 成功:
 * { "code": 200, "message": "ok", "data": { ... } }
 *
 * 失败:
 * { "code": 400, "message": "参数校验失败", "data": null }
 * </pre>
 *
 * <h3>设计要点</h3>
 * <ul>
 *   <li>{@code code}：200 = 业务成功；4xx = 业务错误（参数/权限/资源）；5xx = 系统错误。
 *       与 HTTP 状态码语义对齐但不强制一致——HTTP 状态通常固定 200，
 *       真正的错误码由本字段表达，与 Go 版前端约定保持兼容（迁移规格 5.1 / 15.3）。</li>
 *   <li>{@code message}：人类可读的提示。成功时可省略（默认 {@code "ok"}）。</li>
 *   <li>{@code data}：业务载荷。失败时统一为 {@code null}（不序列化进 JSON）。</li>
 * </ul>
 *
 * <h3>使用建议</h3>
 * <p>Controller 通常不直接 {@code new Result<>()}，而是调用 {@link Resp}
 * 提供的静态工厂方法（{@link Resp#ok(Object)} / {@link Resp#okMsg(String)} /
 * {@link Resp#err(int, String)}），可读性更好。</p>
 */
@JsonInclude(Include.ALWAYS)
public class Result<T> {

    private final int code;
    private final String message;
    private final T data;

    private Result(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    // ============================================================
    //  工厂方法（包内可见，外部请使用 Resp 工具类）
    // ============================================================

    static <T> Result<T> of(int code, String message, T data) {
        return new Result<>(code, message, data);
    }

    static <T> Result<T> ok(T data) {
        return new Result<>(200, "ok", data);
    }

    static Result<Void> okMsg(String message) {
        return new Result<>(200, message == null || message.isEmpty() ? "ok" : message, null);
    }

    static Result<Void> err(int code, String message) {
        return new Result<>(code, message == null ? "" : message, null);
    }

    // ============================================================
    //  访问器
    // ============================================================

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    /**
     * 业务载荷。失败时为 {@code null}，被 Jackson 配置为 {@code Include.ALWAYS}
     * （而不是 {@code NON_NULL}）以保证响应结构对前端完全可预测。
     */
    public T getData() {
        return data;
    }

    // ============================================================
    //  兼容旧 Map 风格
    // ============================================================

    /**
     * 序列化为 {@link Map} 的视图。
     * <p>保留此方法是为了给那些暂时无法改返回类型的内部代码（如 {@code BotAdminService.RespMap}）
     * 提供一条平滑迁移路径；新代码应直接返回 {@link Result}。</p>
     */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("message", message);
        m.put("data", data);
        return m;
    }
}
