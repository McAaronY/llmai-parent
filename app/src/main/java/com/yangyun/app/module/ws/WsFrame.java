package com.yangyun.app.module.ws;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * WebSocket 帧：协议固定三段式 {@code type} / {@code from} / {@code payload}
 * （见 docs/GO_TO_JAVA_MIGRATION_SPEC.md「handleWebSocket」一节）。
 *
 * <p>这不是 HTTP REST 响应，所以不能走 {@code Resp} / {@code Result}
 * （那是统一响应体工具，原来的 {@code Resp.of(Object...)} 拼装方式也已废弃）。</p>
 *
 * <p>{@code payload} 允许为 {@code null}，且按协议必须出现在 JSON 里（Go 版会显式发
 * {@code "payload":null}）。项目全局 ObjectMapper 配的是 {@code NON_NULL}，
 * 因此这里用类级 {@code @JsonInclude(ALWAYS)} 强制输出，与 {@code Result} 保留 data 字段的做法一致。</p>
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record WsFrame(String type, String from, Object payload) {
}
