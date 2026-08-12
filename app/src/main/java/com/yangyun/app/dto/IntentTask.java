package com.yangyun.app.dto;

import java.util.List;

public record IntentTask(
        String intent,
        String agent,
        String subQuery,
        List<String> tools,
        Double confidence
) {}
