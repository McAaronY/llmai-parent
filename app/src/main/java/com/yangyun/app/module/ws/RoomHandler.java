package com.yangyun.app.module.ws;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.common.web.Resp;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * WebSocket 房间处理器（对应 Go handleWebSocket）。
 *
 * <p>连接协议：/public/ws?room={roomId}&clientId={clientId}。
 * 会话保活：30s Ping / 读空闲 60s 断开。消息透传不修改内容。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RoomHandler extends AbstractWebSocketHandler {

    private final RoomManager roomManager;
    private final ObjectMapper objectMapper;

    /** sessionId → {room, clientId} */
    private final Map<String, String[]> sessionIndex = new ConcurrentHashMap<>();
    /** sessionId → 最近活动时间戳 */
    private final Map<String, Long> lastActivity = new ConcurrentHashMap<>();

    private ScheduledExecutorService scheduler;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String room = param(session, "room");
        String clientId = param(session, "clientId");
        if (room == null || clientId == null) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        sessionIndex.put(session.getId(), new String[]{room, clientId});
        touch(session.getId());

        var existing = roomManager.join(room, clientId, session);

        // 向新客户端发送已有用户
        var existingUsers = Resp.of("type", "existing-users", "from", "server", "payload", existing);
        RoomManager.sendQuietly(session, objectMapper.writeValueAsString(existingUsers));

        // 向房内其他人广播 user-joined
        var joined = Resp.of("type", "user-joined", "from", clientId, "payload", null);
        roomManager.broadcast(room, clientId, objectMapper.writeValueAsString(joined));
        log.info("WS 加入 room={} client={}", room, clientId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        touch(session.getId());
        String[] idx = sessionIndex.get(session.getId());
        if (idx == null) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(message.getPayload());
            String to = node.path("to").asText("");
            if (!to.isBlank()) {
                // 点对点转发给目标 clientId（不存在则丢弃），服务端不改内容
                roomManager.sendTo(idx[0], to, message.getPayload());
            } else {
                // 房间广播（排除发送者）
                roomManager.broadcast(idx[0], idx[1], message.getPayload());
            }
        } catch (Exception e) {
            log.warn("WS 消息解析失败: {}", e.getMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String[] idx = sessionIndex.remove(session.getId());
        lastActivity.remove(session.getId());
        if (idx == null) {
            return;
        }
        var left = Resp.of("type", "user-left", "from", idx[1], "payload", null);
        try {
            roomManager.broadcast(idx[0], idx[1], objectMapper.writeValueAsString(left));
        } catch (Exception ignored) {
        }
        roomManager.leave(idx[0], idx[1]);
        log.info("WS 离开 room={} client={} status={}", idx[0], idx[1], status);
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        touch(session.getId());
    }

    /** 30s Ping 保活 + 60s 读空闲断开（对应 gorilla 的 ping/pong 与读超时）。 */
    @jakarta.annotation.PostConstruct
    public void startKeepAlive() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ws-keepalive");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleAtFixedRate(this::sweepAndPing, 30, 30, TimeUnit.SECONDS);
    }

    @jakarta.annotation.PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void sweepAndPing() {
        long now = System.currentTimeMillis();
        for (var entry : roomManager.allRooms()) {
            HashMap<String, WebSocketSession> snapshot = new HashMap<>();
            entry.getValue().lock.lock();
            try {
                snapshot.putAll(entry.getValue().clients);
            } finally {
                entry.getValue().lock.unlock();
            }
            for (var c : snapshot.entrySet()) {
                WebSocketSession s = c.getValue();
                Long last = lastActivity.get(s.getId());
                boolean idle = last == null || now - last > 60_000L;
                if (idle && s.isOpen()) {
                    try {
                        s.close(CloseStatus.GOING_AWAY);
                    } catch (IOException ignored) {
                    }
                    continue;
                }
                if (s.isOpen()) {
                    try {
                        synchronized (s) {
                            s.sendMessage(new PingMessage());
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        // 清理已关闭会话的活动时间戳
        Iterator it = lastActivity.entrySet().iterator();
        while (it.hasNext()) {
            var e = (Map.Entry<String, Long>) it.next();
            if (now - e.getValue() > 120_000L) {
                it.remove();
            }
        }
    }

    private void touch(String sessionId) {
        lastActivity.put(sessionId, System.currentTimeMillis());
    }

    private String param(WebSocketSession session, String name) {
        var query = session.getUri() == null ? null : session.getUri().getQuery();
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }
}
