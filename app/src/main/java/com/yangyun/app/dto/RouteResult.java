package com.yangyun.app.dto;

public record RouteResult(
        String intent,
        Double confidence,
        String targetAgent,
        String toolHint
) {
    public RouteResult(String intent, Double confidence, String targetAgent) {
        this(intent, confidence, targetAgent, "none");
    }
}