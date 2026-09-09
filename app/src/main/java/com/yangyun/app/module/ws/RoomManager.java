package com.yangyun.app.module.ws;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 房间管理（对应 Go webSocket.go 的 rooms 模型）：
 * rooms: Map&lt;roomID, Room&gt;；Room{id, clients: Map&lt;clientID, Session&gt;}，并发安全。
 */
@Slf4j
@Component
public class RoomManager {

    public static class Room {
        public final String id;
        /** clientId → session */
        public final Map<String, WebSocketSession> clients = new LinkedHashMap<>();
        public final transient ReentrantLock lock = new ReentrantLock();

        Room(String id) {
            this.id = id;
        }
    }

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();

    public Room getOrCreate(String roomId) {
        return rooms.computeIfAbsent(roomId, Room::new);
    }

    public void removeIfEmpty(String roomId) {
        Room room = rooms.get(roomId);
        if (room != null) {
            room.lock.lock();
            try {
                if (room.clients.isEmpty()) {
                    rooms.remove(roomId);
                }
            } finally {
                room.lock.unlock();
            }
        }
    }

    /** 加入房间：返回已有其他 client 列表。 */
    public List<String> join(String roomId, String clientId, WebSocketSession session) {
        Room room = getOrCreate(roomId);
        List<String> existing = new ArrayList<>();
        room.lock.lock();
        try {
            for (Map.Entry<String, WebSocketSession> e : room.clients.entrySet()) {
                existing.add(e.getKey());
            }
            room.clients.put(clientId, session);
        } finally {
            room.lock.unlock();
        }
        return existing;
    }

    /** 离开房间。 */
    public void leave(String roomId, String clientId) {
        Room room = rooms.get(roomId);
        if (room == null) {
            return;
        }
        room.lock.lock();
        try {
            room.clients.remove(clientId);
        } finally {
            room.lock.unlock();
        }
        removeIfEmpty(roomId);
    }

    /** 向指定 client 发送（不存在则丢弃）。 */
    public void sendTo(String roomId, String targetClientId, String json) {
        Room room = rooms.get(roomId);
        if (room == null) {
            return;
        }
        WebSocketSession target;
        room.lock.lock();
        try {
            target = room.clients.get(targetClientId);
        } finally {
            room.lock.unlock();
        }
        sendQuietly(target, json);
    }

    /** 房间广播（排除发送者）。 */
    public void broadcast(String roomId, String excludeClientId, String json) {
        Room room = rooms.get(roomId);
        if (room == null) {
            return;
        }
        List<WebSocketSession> targets = new ArrayList<>();
        room.lock.lock();
        try {
            for (Map.Entry<String, WebSocketSession> e : room.clients.entrySet()) {
                if (!e.getKey().equals(excludeClientId)) {
                    targets.add(e.getValue());
                }
            }
        } finally {
            room.lock.unlock();
        }
        for (WebSocketSession s : targets) {
            sendQuietly(s, json);
        }
    }

    /** 全部会话（保活 Ping 用）。 */
    public Set<Map.Entry<String, Room>> allRooms() {
        return rooms.entrySet();
    }

    static void sendQuietly(WebSocketSession session, String json) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            // 写串行化，防止并发写崩溃
            synchronized (session) {
                session.sendMessage(new TextMessage(json));
            }
        } catch (IOException e) {
            log.warn("WS 发送失败: {}", e.getMessage());
        }
    }
}
