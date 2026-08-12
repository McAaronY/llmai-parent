package com.yangyun.app.router;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class ResultMerger {

    public String merge(String userQuery, java.util.List<TaskResult> results) {
        if (results == null || results.isEmpty()) {
            return "无法处理您的请求";
        }

        if (results.size() == 1) {
            return results.get(0).result();
        }

        StringBuilder sb = new StringBuilder();
        sb.append("为您查询到以下结果：\n\n");
        for (TaskResult tr : results) {
            sb.append("【").append(tr.intent()).append("】\n");
            sb.append(tr.result()).append("\n\n");
        }
        return sb.toString().trim();
    }

    public record TaskResult(
            String intent,
            String agent,
            String subQuery,
            String result
    ) {}
}
