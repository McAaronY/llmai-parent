package com.yangyun.llmai.bot.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * Telegram Bot API 轻量 HTTP 封装（对应 Go telegram-bot-api 的 BotClient 能力）。
 * 直接调用 https://api.telegram.org/bot{token}/…，无需 SDK。
 *
 * <p>新增能力：sendChatAction（AI 管家"输入中"提示）、sendDice（游戏）、
 * restrictChatMember / unrestrictChatMember（群聊原生禁言）。</p>
 */
@Slf4j
@Component
public class TelegramClient {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper om = new ObjectMapper();

    /** 通用 JSON API 调用。 */
    public JsonNode callApi(String token, String method, ObjectNode payload) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.telegram.org/bot" + token + "/" + method))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            JsonNode root = om.readTree(resp.body());
            if (!root.path("ok").asBoolean(false)) {
                throw new IllegalStateException(root.path("description").asText("telegram api error"));
            }
            return root.path("result");
        } catch (Exception e) {
            log.warn("[Telegram] API {} 调用失败: {}", method, e.getMessage());
            throw new RuntimeException(e.getMessage(), e);
        }
    }

    private ObjectNode obj() {
        return om.createObjectNode();
    }

    /** 设置 Webhook。 */
    public boolean setWebhook(String token, String url) {
        ObjectNode p = obj();
        p.put("url", url);
        callApi(token, "setWebhook", p);
        return true;
    }

    /** 校验 token 是否有效（getMe）。 */
    public boolean isValidToken(String token) {
        try {
            callApi(token, "getMe", obj());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 发送文本消息；parseMode 可空；markup 可空（InlineKeyboardMarkup 节点）。返回 result 节点。 */
    public JsonNode sendMessage(String token, long chatId, String text, String parseMode, JsonNode markup) {
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("text", text == null ? "" : text);
        if (parseMode != null && !parseMode.isBlank()) {
            p.put("parse_mode", parseMode);
        }
        attachMarkup(p, markup);
        return callApi(token, "sendMessage", p);
    }

    public JsonNode sendMessage(String token, long chatId, String text) {
        return sendMessage(token, chatId, text, null, null);
    }

    /** 发送会话动作提示（如 typing），失败仅告警不抛出——纯 UX 增强。 */
    public void sendChatAction(String token, long chatId, String action) {
        try {
            ObjectNode p = obj();
            p.put("chat_id", chatId);
            p.put("action", action == null || action.isBlank() ? "typing" : action);
            callApi(token, "sendChatAction", p);
        } catch (Exception e) {
            log.warn("[Telegram] sendChatAction 失败 chat={}: {}", chatId, e.getMessage());
        }
    }

    /** 发送 Telegram 原生骰子动画，result.dice.value 为点数 1~6。 */
    public JsonNode sendDice(String token, long chatId) {
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("emoji", "🎲");
        return callApi(token, "sendDice", p);
    }

    /**
     * 群聊原生禁言：关闭发言权限直到 untilEpochSeconds（0 或过去时间 = 永久）。
     * 需要 Bot 在该群具有管理员权限，失败仅告警。
     */
    public void restrictChatMember(String token, long chatId, long userId, long untilEpochSeconds) {
        ObjectNode perms = obj();
        perms.put("can_send_messages", false);
        perms.put("can_send_audios", false);
        perms.put("can_send_documents", false);
        perms.put("can_send_photos", false);
        perms.put("can_send_videos", false);
        perms.put("can_send_voice_notes", false);
        perms.put("can_send_polls", false);
        perms.put("can_send_other_messages", false);
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("user_id", userId);
        p.set("permissions", perms);
        if (untilEpochSeconds > 0) {
            p.put("until_date", untilEpochSeconds);
        }
        log.info("[Telegram] restrictChatMember chat={} user={} until={}", chatId, userId, untilEpochSeconds);
        callApi(token, "restrictChatMember", p);
    }

    /** 解除群聊禁言（恢复默认发言权限）。 */
    public void unrestrictChatMember(String token, long chatId, long userId) {
        ObjectNode perms = obj();
        perms.put("can_send_messages", true);
        perms.put("can_send_audios", true);
        perms.put("can_send_documents", true);
        perms.put("can_send_photos", true);
        perms.put("can_send_videos", true);
        perms.put("can_send_voice_notes", true);
        perms.put("can_send_polls", true);
        perms.put("can_send_other_messages", true);
        perms.put("can_add_web_page_previews", true);
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("user_id", userId);
        p.set("permissions", perms);
        log.info("[Telegram] unrestrictChatMember chat={} user={}", chatId, userId);
        callApi(token, "restrictChatMember", p);
    }

    /** 通过 URL 发送图片（sendPhoto）。 */
    public JsonNode sendPhotoByUrl(String token, long chatId, String photoUrl, String caption, JsonNode markup) {
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("photo", photoUrl);
        if (caption != null && !caption.isBlank()) {
            p.put("caption", caption);
        }
        if (markup != null) {
            p.put("parse_mode", "Markdown");
        }
        attachMarkup(p, markup);
        return callApi(token, "sendPhoto", p);
    }

    /** 通过 URL 发送视频（sendVideo）。 */
    public JsonNode sendVideoByUrl(String token, long chatId, String videoUrl, String caption, JsonNode markup) {
        ObjectNode p = obj();
        p.put("chat_id", chatId);
        p.put("video", videoUrl);
        if (caption != null && !caption.isBlank()) {
            p.put("caption", caption);
        }
        if (markup != null) {
            p.put("parse_mode", "Markdown");
        }
        attachMarkup(p, markup);
        return callApi(token, "sendVideo", p);
    }

    /** 上传本地文件发送：isVideo=true 用 sendVideo 否则 sendDocument。返回 result。 */
    public JsonNode sendFile(String token, long chatId, String filename, byte[] bytes, boolean isVideo) throws Exception {
        String boundary = "----JavaBoundary" + System.nanoTime();
        String method = isVideo ? "sendVideo" : "sendDocument";
        String fileField = isVideo ? "video" : "document";

        var out = new java.io.ByteArrayOutputStream();
        writePart(out, boundary, "chat_id", String.valueOf(chatId));
        byte[] head = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + fileField + "\"; filename=\""
                + filename.replace("\"", "") + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        out.write(head);
        out.write(bytes);
        out.write(tail);

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://api.telegram.org/bot" + token + "/" + method))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode root = om.readTree(resp.body());
        if (!root.path("ok").asBoolean(false)) {
            throw new IllegalStateException(root.path("description").asText("telegram api error"));
        }
        return root.path("result");
    }

    /** 回调确认。 */
    public void answerCallbackQuery(String token, String callbackQueryId, String text) {
        try {
            ObjectNode p = obj();
            p.put("callback_query_id", callbackQueryId);
            p.put("text", text);
            callApi(token, "answerCallbackQuery", p);
        } catch (Exception e) {
            log.warn("answerCallbackQuery 失败: {}", e.getMessage());
        }
    }

    /** 构建 InlineKeyboardMarkup 节点：buttons 为二维结构 [行][{text,url}]。 */
    public ObjectNode buildMarkup(List<List<String[]>> rows) {
        ArrayNode markupRows = om.createArrayNode();
        for (List<String[]> row : rows) {
            ArrayNode r = om.createArrayNode();
            for (String[] btn : row) {
                ObjectNode b = om.createObjectNode();
                b.put("text", btn[0]);
                b.put("url", btn[1]);
                r.add(b);
            }
            markupRows.add(r);
        }
        ObjectNode markup = om.createObjectNode();
        markup.set("inline_keyboard", markupRows);
        return markup;
    }

    private void attachMarkup(ObjectNode payload, JsonNode markup) {
        if (markup != null && markup.isObject()) {
            payload.set("reply_markup", markup);
        }
    }

    private void writePart(java.io.ByteArrayOutputStream out, String boundary, String name, String value)
            throws Exception {
        out.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
