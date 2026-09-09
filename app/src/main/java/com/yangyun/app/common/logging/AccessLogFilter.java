package com.yangyun.app.common.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * HTTP 访问日志（对应 Go 版 logrus + file-rotatelogs 的访问日志中间件）。
 *
 * <p>格式：{@code yyyy-MM-dd HH:mm:ss [状态码] METHOD PATH 耗时 客户端IP}，
 * 通过 ACCESS logger 输出，由 logback-spring.xml 双写控制台与 ./logs/app.log。</p>
 */
@Slf4j(topic = "ACCESS")
public class AccessLogFilter extends OncePerRequestFilter {

    private static final java.time.format.DateTimeFormatter FMT =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long costMs = (System.nanoTime() - start) / 1_000_000;
            String ip = clientIp(request);
            log.info("{} [{}] {} {} {}ms {}",
                    java.time.LocalDateTime.now().format(FMT),
                    response.getStatus(),
                    request.getMethod(),
                    request.getRequestURI(),
                    costMs,
                    ip);
        }
    }

    private String clientIp(HttpServletRequest request) {
        String[] headers = {"X-Forwarded-For", "X-Real-Ip"};
        for (String h : headers) {
            String v = request.getHeader(h);
            if (v != null && !v.isBlank()) {
                int idx = v.indexOf(',');
                return idx > 0 ? v.substring(0, idx).trim() : v.trim();
            }
        }
        return request.getRemoteAddr();
    }
}
