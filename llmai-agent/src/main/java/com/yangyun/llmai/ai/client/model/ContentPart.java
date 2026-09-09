package com.yangyun.llmai.ai.client.model;

public record ContentPart(
        String type,          // "text" | "image_url" | "file"
        String text,
        ImageUrl imageUrl,
        String fileId
) {
    public record ImageUrl(String url, String detail) {}  // detail: "auto"/"low"/"high"
}

