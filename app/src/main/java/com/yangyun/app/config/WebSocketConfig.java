package com.yangyun.app.config;

import com.yangyun.app.module.ws.RoomHandler;
import com.yangyun.llmai.common.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * WebSocket 配置（对应 gorilla/websocket 原生 WS 端点，非 STOMP）。
 *
 * <p>Origin 白名单 + clientId 必填校验；单条消息上限 512KB。</p>
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final RoomHandler roomHandler;
    private final AppProperties props;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(roomHandler, "/public/ws")
                .addInterceptors(originInterceptor())
                .setAllowedOrigins("*"); // Origin 校验由拦截器完成
    }

    /** 消息缓冲上限 512KB。 */
    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(512 * 1024);
        container.setMaxBinaryMessageBufferSize(512 * 1024);
        return container;
    }

    private HandshakeInterceptor originInterceptor() {
        return new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler wsHandler, Map<String, Object> attributes) {
                String origin = request.getHeaders().getOrigin();
                // 无 Origin 头（非浏览器）直接放行
                if (origin == null || origin.isBlank()) {
                    return true;
                }
                if (isAllowedOrigin(origin)) {
                    return true;
                }
                // 缺 clientId 也拒绝
                String query = ((ServletServerHttpRequest) request).getServletRequest().getQueryString();
                if (query != null && !query.contains("clientId=")) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler wsHandler, Exception exception) {
            }
        };
    }

    /** 白名单：localhost:3000 / localhost:8081 + ALLOWED_WS_ORIGIN（惰性读取环境变量）。 */
    private boolean isAllowedOrigin(String origin) {
        if (origin.equals("http://localhost:3000") || origin.equals("http://localhost:8081")) {
            return true;
        }
        String extra = props.getAllowedWsOrigin();
        return extra != null && !extra.isBlank() && origin.equals(extra.trim());
    }
}
