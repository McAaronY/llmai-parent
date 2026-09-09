package com.yangyun.llmai.common.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 应用配置（对应 Go 版 godotenv 加载的 .env 环境变量，见迁移规格第 3 节）。
 * application.properties 中通过 ${ENV_NAME:default} 占位符绑定。
 */
@Slf4j
@Data
@Component
@ConfigurationProperties(prefix = "hub")
public class AppProperties {

    /** JWT_SECRET：必填，长度 ≥ 32，不足启动失败 */
    private String jwtSecret;

    /** KEY：AES 加解密密钥（Bot token 落库加密用），Bot 功能依赖 */
    private String key;

    /** webhookURL：Telegram Webhook 地址前缀，实际地址 = 前缀 + 明文 botToken */
    private String webhookUrl;

    /** REPO_NAME：目标仓库名，缺失时启动失败（Go 版 panic 语义保留） */
    private String repoName;

    /** GITHUB_OWNER / GITHUB_USERNAME：仓库属主 */
    private String githubOwner;

    /** GITHUB_TOKEN：GitHub OAuth Token */
    private String githubToken;

    /** STOCK_HTTP_URL：股票行情上游接口完整 URL */
    private String stockHttpUrl;

    /** FILE_ROOT：文件服务允许根目录（防穿越边界），默认 ./ */
    private String fileRoot = "./";

    /** ALLOWED_WS_ORIGIN：追加放行的 WebSocket Origin */
    private String allowedWsOrigin;

    /**
     * 启动校验（迁移规格 5.7 第 1 步）：JWT_SECRET 长度 ≥ 32 否则启动失败。
     * GitHub 三项（REPO_NAME/GITHUB_OWNER/GITHUB_TOKEN）按规格 §15.5 采用延迟校验：
     * 缺失时仅告警，首次使用仓库功能时报错，避免影响其他功能启动。
     */
    @PostConstruct
    public void validate() {
        if (jwtSecret == null || jwtSecret.getBytes().length < 32) {
            throw new IllegalStateException("JWT_SECRET 未配置或长度不足 32 位，拒绝启动");
        }
        if (repoName == null || repoName.isBlank()
                || githubOwner == null || githubOwner.isBlank()
                || githubToken == null || githubToken.isBlank()) {
            log.warn("GitHub 配置不完整（REPO_NAME/GITHUB_OWNER/GITHUB_TOKEN），仓库功能不可用");
        }
    }

    public boolean gitReady() {
        return repoName != null && !repoName.isBlank()
                && githubOwner != null && !githubOwner.isBlank()
                && githubToken != null && !githubToken.isBlank();
    }

    public boolean botEnvReady() {
        return key != null && !key.isBlank() && webhookUrl != null && !webhookUrl.isBlank();
    }

    public boolean stockConfigured() {
        return stockHttpUrl != null && !stockHttpUrl.isBlank();
    }

    public java.nio.file.Path fileRootPath() {
        return java.nio.file.Paths.get(fileRoot == null || fileRoot.isBlank() ? "./" : fileRoot)
                .toAbsolutePath().normalize();
    }
}
