package com.yangyun.llmai.auth.oauth;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import lombok.Data;

/**
 * 第三方 OAuth 配置（hub.oauth.*）：provider 名（github/gitee/...）对应一组 JustAuth 参数。
 *
 * <p>
 * application.properties 中通过环境变量占位符绑定，例如：
 * </p>
 * 
 * <pre>
 * hub.oauth.enabled=true
 * hub.oauth.providers.github.client-id=${GITHUB_CLIENT_ID:}
 * hub.oauth.providers.github.client-secret=${GITHUB_CLIENT_SECRET:}
 * hub.oauth.providers.github.redirect-uri=https://app.example.com/auth/callback/github
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "hub.oauth")
public class OAuthProperties {

    /** 全局开关：是否启用第三方登录 */
    private boolean enabled;

    /** provider 名称 -> 配置 */
    private Map<String, Provider> providers = new HashMap<>();

    @Data
    public static class Provider {

        private String clientId;

        private String clientSecret;

        /** 授权回调地址 */
        private String redirectUri;
    }
}
