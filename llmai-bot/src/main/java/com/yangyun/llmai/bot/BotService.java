package com.yangyun.llmai.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.common.config.AppProperties;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.BotEntity;
import com.yangyun.llmai.common.db.entity.TUserEntity;
import com.yangyun.llmai.common.db.entity.UserMessageEntity;
import com.yangyun.llmai.common.db.mapper.BotMapper;
import com.yangyun.llmai.common.db.mapper.TUserMapper;
import com.yangyun.llmai.common.db.mapper.UserMessageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Telegram Bot 业务逻辑（对应 Go internal/server/bot.go）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotService {

    private final BotMapper botMapper;
    private final TUserMapper tUserMapper;
    private final UserMessageMapper userMessageMapper;
    private final BotRegistry registry;
    private final AesCipher aesCipher;
    private final TelegramClient telegram;
    private final AppProperties props;
    private final JdbcTemplate jdbcTemplate;
    private final BotRedisRepository redisRepo;

    // ==================== 工具函数（规格 8.2） ====================

    private static final Set<String> VIDEO_EXTS = Set.of(".mp4", ".mov", ".avi", ".mkv");

    public static boolean isVideo(String filename) {
        if (filename == null) {
            return false;
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0) {
            return false;
        }
        return VIDEO_EXTS.contains(filename.substring(dot).toLowerCase());
    }

    public static String replacePlaceholder(String tpl, String name, String value) {
        if (tpl == null) {
            return "";
        }
        return tpl.replace("{{" + name + "}}", value == null ? "" : value);
    }

    /** scheme ∈ {http, https, tg} 且 host 非空。 */
    public static boolean isValidURL(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(raw);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            return (scheme.equals("http") || scheme.equals("https") || scheme.equals("tg"))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (Exception e) {
            return false;
        }
    }

    // ==================== 接口实现（规格 8.3） ====================

    /** POST /api/bot/add。 */
    public Result<Void> addBot(String encryptedToken) {
        String plain;
        try {
            plain = aesCipher.decrypt(encryptedToken);
        } catch (Exception e) {
            return Resp.err(400, "Failed to decrypt token");
        }
        // 先删旧记录（按密文）
        botMapper.delete(new LambdaQueryWrapper<BotEntity>().eq(BotEntity::getToken, encryptedToken));
        // 内存中不存在则初始化 webhook
        if (!registry.contains(plain)) {
            try {
                telegram.setWebhook(plain, props.getWebhookUrl() + plain);
            } catch (Exception e) {
                return Resp.err(400, "bot init fail: " + e.getMessage());
            }
            registry.put(plain);
        }
        // upsert 入库（token 已有唯一索引，真正生效的 upsert）
        jdbcTemplate.update("""
                INSERT INTO bots(token, active) VALUES (?, 1)
                ON DUPLICATE KEY UPDATE token = VALUES(token), active = 1
                """, encryptedToken);
        log.info("[Bot管理] 添加 Bot 成功（尾号 {}）", Tokens.mask(plain));
        return Resp.okMsg("Bot added successfully");
    }

    /** GET /api/bot/bots。后台管理增强：附 online 运行状态与当日消息数（来自 Redis 统计）。 */
    public Result<List<Map<String, Object>>> listBots() {
        try {
            List<Map<String, Object>> rows = new java.util.ArrayList<>();
            for (BotEntity row : botMapper.selectList(null)) {
                Map<String, Object> item = new java.util.LinkedHashMap<>();
                item.put("id", row.getId());
                item.put("token", row.getToken());
                item.put("active", row.getActive());
                String plain = decryptQuietly(row.getToken());
                boolean online = plain != null && registry.contains(plain);
                item.put("online", online);
                item.put("todayStat", online
                        ? redisRepo.todayStat(Tokens.sha256(plain)) : Map.of());
                rows.add(item);
            }
            log.info("[Bot管理] 查询 Bot 列表：共 {} 条，在线 {} 个",
                    rows.size(), rows.stream().filter(r -> Boolean.TRUE.equals(r.get("online"))).count());
            return Resp.ok(rows);
        } catch (Exception e) {
            log.error("[Bot管理] 查询 Bot 列表失败: {}", e.getMessage(), e);
            return Resp.err(400, e.getMessage());
        }
    }

    /** POST /api/bot/toggle。 */
    public Result<Void> toggle(String encryptedToken, boolean active) {
        BotEntity upd = new BotEntity();
        upd.setActive(active ? 1 : 0);
        botMapper.update(upd, new LambdaQueryWrapper<BotEntity>().eq(BotEntity::getToken, encryptedToken));
        if (active) {
            String plain;
            try {
                plain = aesCipher.decrypt(encryptedToken);
            } catch (Exception e) {
                return Resp.err(400, "Invalid bot token");
            }
            if (!telegram.isValidToken(plain)) {
                return Resp.err(400, "Invalid bot token");
            }
            registry.put(plain); // 双写内存 + Redis
            log.info("[Bot管理] 启用 Bot（尾号 {}）", Tokens.mask(plain));
            return Resp.okMsg("Bot enabled");
        }
        registry.remove(decryptQuietly(encryptedToken));
        log.info("[Bot管理] 停用 Bot（尾号 {}）", Tokens.mask(decryptQuietly(encryptedToken)));
        return Resp.okMsg("Bot disabled");
    }

    /** POST /api/bot/delete。 */
    public Result<Void> delete(String encryptedToken) {
        botMapper.delete(new LambdaQueryWrapper<BotEntity>().eq(BotEntity::getToken, encryptedToken));
        String plain = decryptQuietly(encryptedToken);
        registry.remove(plain);
        log.info("[Bot管理] 删除 Bot（尾号 {}）", Tokens.mask(plain));
        return Resp.okMsg("Bot deleted");
    }

    /** GET /api/bot/userId?token=<密文>。 */
    public Result<List<TUserEntity>> listUsersByToken(String encryptedToken) {
        if (encryptedToken == null || encryptedToken.isBlank()) {
            return Resp.err(400, "token is empty");
        }
        List<TUserEntity> rows = tUserMapper.selectList(
                new LambdaQueryWrapper<TUserEntity>().eq(TUserEntity::getToken, encryptedToken));
        return Resp.ok(rows);
    }

    /** POST /api/bot/sendMessage（修复原版漏传 token 的 Bug）。 */
    public Result<Void> sendMessage(String encryptedToken, Long userId, String text) {
        String plain = requireBot(encryptedToken);
        TUserEntity tu = tUserMapper.selectOne(
                new LambdaQueryWrapper<TUserEntity>().eq(TUserEntity::getUserId, userId));
        if (tu == null || tu.getChatId() == null || tu.getChatId() == 0) {
            return Resp.err(400, "ChatID not found");
        }
        JsonNode result = telegram.sendMessage(plain, tu.getChatId(), text);
        long messageId = result.path("message_id").asLong();
        insertMessage(encryptedToken, userId, messageId, null, null, "text", text);
        return Resp.okMsg("Message sent");
    }

    /** POST /api/bot/upload。 */
    public Result<Map<String, Object>> upload(String encryptedToken, String chatIdStr, String originalFilename, byte[] bytes)
            throws Exception {
        Path uploads = Paths.get("./uploads");
        Files.createDirectories(uploads);
        String safeName = Paths.get(originalFilename == null ? "file" : originalFilename)
                .getFileName().toString(); // basename 清洗，防穿越（迁移规格 15.8）
        File dest = uploads.resolve(safeName).toFile();
        Files.write(dest.toPath(), bytes);

        String plain = requireBot(encryptedToken);
        long chatId = Long.parseLong(chatIdStr.trim());
        boolean video = isVideo(safeName);
        JsonNode result = telegram.sendFile(plain, chatId, safeName, bytes, video);
        String fileId = result.path(video ? "video" : "document").path("file_id").asText("");
        long messageId = result.path("message_id").asLong();
        insertMessage(encryptedToken, chatId, messageId, null, safeName, "file", fileId);
        return Resp.ok(Map.of("fileId", fileId));
    }

    /** GET /api/bot/getAllMessage。 */
    public Result<List<UserMessageEntity>> getAllMessage() {
        List<UserMessageEntity> rows = userMessageMapper.selectList(
                new LambdaQueryWrapper<UserMessageEntity>().orderByDesc(UserMessageEntity::getCreatedAt));
        return Resp.ok(rows);
    }

    /** POST /api/bot/sendTemplate —— 模板公告群发。 */
    public Result<Void> sendTemplate(String encryptedToken, String template, String date) {
        String plain = requireBot(encryptedToken);
        List<TUserEntity> users = tUserMapper.selectList(
                new LambdaQueryWrapper<TUserEntity>().eq(TUserEntity::getToken, encryptedToken));
        for (TUserEntity u : users) {
            String rendered = replacePlaceholder(replacePlaceholder(template, "name", u.getUsername()),
                    "date", date);
            try {
                JsonNode result = telegram.sendMessage(plain, u.getChatId(), rendered);
                UserMessageEntity m = new UserMessageEntity();
                m.setToken(encryptedToken);
                m.setUserId(u.getUserId());
                m.setMessageType("announcement");
                m.setContent(rendered);
                m.setCreatedAt(new Date());
                userMessageMapper.insert(m);
            } catch (Exception e) {
                log.warn("公告发送失败 user {}: {}", u.getUserId(), e.getMessage());
            }
        }
        return Resp.okMsg("Announcement sent");
    }

    /**
     * POST /api/bot/sendMarkdown —— 富媒体卡片消息。
     * 注意：与原版一致，收件人只取该 token 下第一条 t_users 记录（规格 15.4）。
     */
    public Result<Void> sendMarkdown(SendMarkdownRequest req) {
        // 按钮校验
        int total = 0;
        if (req.buttons() != null) {
            for (int i = 0; i < req.buttons().size(); i++) {
                var row = req.buttons().get(i);
                if (row.size() > 3) {
                    return Resp.err(400, "第 " + (i + 1) + " 行按钮数量超过 3 个限制");
                }
                for (int j = 0; j < row.size(); j++) {
                    SendMarkdownRequest.Button b = row.get(j);
                    if (b.text() == null || b.text().isBlank()) {
                        return Resp.err(400, "第 " + (i + 1) + " 行第 " + (j + 1) + " 个按钮：按钮文字不能为空");
                    }
                    if (b.url() == null || b.url().isBlank()) {
                        return Resp.err(400, "第 " + (i + 1) + " 行第 " + (j + 1) + " 个按钮：按钮 URL 不能为空");
                    }
                    if (!isValidURL(b.url())) {
                        return Resp.err(400, "第 " + (i + 1) + " 行第 " + (j + 1) + " 个按钮：按钮 URL 非法");
                    }
                    total++;
                }
            }
            if (total > 10) {
                return Resp.err(400, "按钮总数超过 10 个限制");
            }
        }

        String plain = requireBot(req.token());
        TUserEntity first = tUserMapper.selectList(new LambdaQueryWrapper<TUserEntity>()
                        .eq(TUserEntity::getToken, req.token())
                        .last("LIMIT 1"))
                .stream().findFirst().orElse(null);
        if (first == null) {
            return Resp.err(400, "chat_Id 未找到（用户未绑定或 token 无效）");
        }
        long chatId = first.getChatId() == null ? 0 : first.getChatId();
        if (chatId == 0) {
            return Resp.err(400, "chat_Id not found");
        }

        ObjectNode markup = telegram.buildMarkup(req.buttons() == null ? List.of() : req.buttons()
                .stream()
                .map(row -> row.stream()
                        .map(b -> new String[]{b.text(), b.url()})
                        .toList())
                .toList());

        String type = req.type() == null ? "text" : req.type();
        switch (type) {
            case "img" -> telegram.sendPhotoByUrl(plain, chatId, req.photoUrl(),
                    req.template() == null ? "" : req.template(), markup);
            case "video" -> telegram.sendVideoByUrl(plain, chatId, req.videoUrl(),
                    req.template() == null ? "" : req.template(), markup);
            default -> telegram.sendMessage(plain, chatId, req.template() == null ? "" : req.template(),
                    "Markdown", markup);
        }
        return Resp.okMsg("发送成功");
    }

    // ==================== 私有辅助 ====================

    private String requireBot(String encryptedToken) {
        String plain;
        try {
            plain = aesCipher.decrypt(encryptedToken);
        } catch (Exception e) {
            throw new BusinessException(400, "Failed to decrypt token");
        }
        if (!registry.contains(plain)) {
            throw new BusinessException(400, "Bot not found");
        }
        return plain;
    }

    private String decryptQuietly(String encryptedToken) {
        try {
            return aesCipher.decrypt(encryptedToken);
        } catch (Exception e) {
            return null;
        }
    }

    void insertMessage(String token, Long userId, Long messageId, Long videoId, String fileName,
                       String type, String content) {
        UserMessageEntity m = new UserMessageEntity();
        m.setToken(token);
        m.setUserId(userId);
        m.setMessageId(messageId);
        m.setVideoId(videoId);
        m.setFileName(fileName);
        m.setMessageType(type);
        m.setContent(content);
        m.setCreatedAt(new Date());
        userMessageMapper.insert(m);
    }
}
