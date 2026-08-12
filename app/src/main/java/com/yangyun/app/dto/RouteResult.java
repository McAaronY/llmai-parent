package com.yangyun.app.dto;

import java.util.List;

public record RouteResult(
        List<IntentTask> tasks,
        String summary
) {
    public RouteResult(List<IntentTask> tasks) {
        this(tasks, tasks.size() + "个意图");
    }
}
