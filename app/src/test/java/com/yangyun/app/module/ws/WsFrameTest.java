package com.yangyun.app.module.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.config.JacksonConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WebSocket 帧 {@link WsFrame} 的形状测试。
 *
 * <p>关键点：WS 协议是 {@code type/from/payload} 三段式，不走统一 REST 响应体；
 * {@code payload} 为 null 时也必须出现在 JSON 里（Go 版行为），
 * 而项目全局 ObjectMapper 用的是 {@code NON_NULL}，靠 {@code @JsonInclude(ALWAYS)} 兜住。</p>
 */
class WsFrameTest {

    /** 用生产环境同一个 JacksonConfig，保证测试的就是线上真正会发出去的报文 */
    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();

    @Test
    @DisplayName("payload 为 null 时仍然输出 \"payload\":null")
    void nullPayloadIsKeptInJson() throws Exception {
        String json = objectMapper.writeValueAsString(new WsFrame("user-joined", "client-1", null));

        assertThat(json).isEqualTo("{\"type\":\"user-joined\",\"from\":\"client-1\",\"payload\":null}");
    }

    @Test
    @DisplayName("payload 有值时按原样序列化")
    void payloadSerialized() throws Exception {
        String json = objectMapper.writeValueAsString(
                new WsFrame("existing-users", "server", List.of("a", "b")));

        assertThat(json).isEqualTo("{\"type\":\"existing-users\",\"from\":\"server\",\"payload\":[\"a\",\"b\"]}");
    }
}
