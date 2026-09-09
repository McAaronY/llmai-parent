package com.yangyun.llmai.bot;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * POST /api/bot/sendMarkdown 请求体。
 * 全局 Jackson 为 SNAKE_CASE，photo_url / video_url 自动映射。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SendMarkdownRequest(
        String type,
        String token,
        String template,
        String date,
        List<List<Button>> buttons,
        String photoUrl,
        String videoUrl) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Button(String text, String url) {
    }
}
