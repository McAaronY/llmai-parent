package com.yangyun.llmai.common.web;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一响应构造器（Controller 层的"快捷方式"）。
 *
 * <p>所有 HTTP 接口必须通过本类返回 {@link Result}，序列化后字段固定为
 * {@code code}/{@code message}/{@code data} 三段式（详见 {@link Result}）。</p>
 *
 * <h3>典型用法</h3>
 * <pre>
 * // 成功：携带业务数据
 * return Resp.ok(user);
 *
 * // 成功：只返回消息
 * return Resp.okMsg("保存成功");
 *
 * // 业务错误
 * return Resp.err(400, "参数不合法");
 *
 * // 成功：内嵌 data（用于分页/复合响应）
 * return Resp.ok(Map.of("list", rows, "total", total));
 * </pre>
 *
 * <p>与 Go 版 gin 的 {@code c.JSON(...)} 约定保持一致：
 * HTTP 状态码大多为 200，错误信息靠 body 中的 {@code code} 表达。</p>
 */
public final class Resp {

    private Resp() {
    }

    // ============================================================
    //  推荐 API：强类型 Result
    // ============================================================

    /** 成功，data = payload，message = "ok"。 */
    public static <T> Result<T> ok(T data) {
        return Result.ok(data);
    }

    /** 成功，无 data 负载，message 自定义。
     *  返回 {@code Result<T>} 占位类型，方便在 {@code Result<X>} 方法里直接返回。 */
    @SuppressWarnings("unchecked")
    public static <T> Result<T> okMsg(String message) {
        return (Result<T>) Result.okMsg(message);
    }

    /** 业务错误：code 非 200，data = null。
     *  返回 {@code Result<T>} 占位类型，方便 Controller/Service 在返回
     *  {@code Result<User>} 等带泛型的方法里直接 {@code return Resp.err(400, "...");}。 */
    @SuppressWarnings("unchecked")
    public static <T> Result<T> err(int code, String message) {
        return (Result<T>) Result.err(code, message);
    }

    /** 直接传 code/message/data 三元组（用于复合字段响应，例如分页）。 */
    public static <T> Result<T> of(int code, String message, T data) {
        return Result.of(code, message, data);
    }

    // ============================================================
    //  兼容旧 Map 风格：仍保留，但已不推荐
    //  （会在 AGENTS.md 中标记为 deprecated 路径）
    // ============================================================

    /**
     * 仅用于内部 Service 层（如 BotAdminService.RespMap）临时构造响应 Map。
     * Controller 层应使用 {@link #ok(Object)} / {@link #err(int, String)} 等。
     */
    @Deprecated
    public static Map<String, Object> of(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    /**
     * 旧风格 ok：直接构造一个带 code=200 的 Map（不推荐）。
     * 保留仅为兼容老代码；新代码应使用 {@link #ok(Object)}。
     */
    @Deprecated
    public static Map<String, Object> okLegacy(Object... kv) {
        return okMap(200, kv);
    }

    /** 旧风格 err：直接构造一个错误 Map（不推荐）。 */
    @Deprecated
    public static Map<String, Object> errLegacy(int code, String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        map.put("message", message);
        return map;
    }

    private static Map<String, Object> okMap(int code, Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
