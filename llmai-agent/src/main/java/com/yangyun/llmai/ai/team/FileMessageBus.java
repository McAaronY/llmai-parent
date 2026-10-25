package com.yangyun.llmai.ai.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于文件的消息总线实现
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 * 使用 JSON Lines 格式存储消息，支持持久化和跨进程通信
 * 目录结构: .team/inbox/{teammateName}.jsonl
 */
@Component
public class FileMessageBus implements MessageBus {

    private static final Logger log = LoggerFactory.getLogger(FileMessageBus.class);

    private final Path inboxDir;
    private final ObjectMapper objectMapper;
    private final AtomicLong messageIdGenerator = new AtomicLong(System.currentTimeMillis() * 1000);
    private final Map<String, Long> lastReadOffset = new ConcurrentHashMap<>();

    public FileMessageBus(ObjectMapper objectMapper, TeamProperties properties) {
        this.objectMapper = objectMapper;
        this.inboxDir = Paths.get(properties.getInboxDir()).toAbsolutePath();
        try {
            Files.createDirectories(inboxDir);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建收件箱目录: " + inboxDir, e);
        }
        log.info("📬 消息总线初始化完成: {}", inboxDir);
    }

    @Override
    public void broadcast(String from, String content) {
        try {
            List<Teammate> teammates = TeammateManager.getAllTeammatesStatic();
            for (Teammate teammate : teammates) {
                if (!teammate.name().equals(from)) {
                    send(from, teammate.name(), content);
                }
            }
        } catch (Exception e) {
            log.error("广播消息失败: {}", e.getMessage(), e);
        }
    }

    @Override
    public void send(String from, String to, String content) {
        Path inboxFile = inboxDir.resolve(to + ".jsonl");
        long id = messageIdGenerator.incrementAndGet();
        Message message = new Message(id, from, content, Instant.now().toEpochMilli());

        try {
            String json = objectMapper.writeValueAsString(message);
            Files.writeString(inboxFile, json + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            log.debug("📨 消息发送: {} -> {} (id={})", from, to, id);
        } catch (IOException e) {
            log.error("发送消息失败: {} -> {}", from, to, e);
        }
    }

    @Override
    public List<Message> pollInbox(String teammateName) {
        Path inboxFile = inboxDir.resolve(teammateName + ".jsonl");
        if (!Files.exists(inboxFile)) {
            return Collections.emptyList();
        }

        Long lastOffset = lastReadOffset.getOrDefault(teammateName, 0L);
        List<Message> messages = new ArrayList<>();

        try (var lines = Files.lines(inboxFile)) {
            List<String> allLines = lines.toList();
            for (int i = lastOffset.intValue(); i < allLines.size(); i++) {
                String line = allLines.get(i).trim();
                if (!line.isEmpty()) {
                    try {
                        Message msg = objectMapper.readValue(line, Message.class);
                        messages.add(msg);
                    } catch (Exception e) {
                        log.warn("解析消息失败: {}", line, e);
                    }
                }
            }
            lastReadOffset.put(teammateName, (long) allLines.size());
        } catch (IOException e) {
            log.error("读取收件箱失败: {}", teammateName, e);
        }

        messages.sort(Comparator.comparingLong(Message::timestamp));
        return messages;
    }

    @Override
    public void markRead(String teammateName, long messageId) {
        // 基于文件行号的实现，markRead 通过更新 lastReadOffset 实现
        // 实际应用中可能需要更精细的已读标记
        log.debug("标记已读: {} messageId={}", teammateName, messageId);
    }

    /**
     * 获取指定队友的未读消息数（用于状态展示）
     */
    public int unreadCount(String teammateName) {
        Path inboxFile = inboxDir.resolve(teammateName + ".jsonl");
        if (!Files.exists(inboxFile)) {
            return 0;
        }
        Long lastOffset = lastReadOffset.getOrDefault(teammateName, 0L);
        try (var lines = Files.lines(inboxFile)) {
            long total = lines.count();
            return Math.max(0, (int) (total - lastOffset));
        } catch (IOException e) {
            return 0;
        }
    }
}