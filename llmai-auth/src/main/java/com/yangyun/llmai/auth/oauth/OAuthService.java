package com.yangyun.llmai.auth.oauth;

import com.yangyun.llmai.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import me.zhyd.oauth.AuthRequestBuilder;
import me.zhyd.oauth.config.AuthConfig;
import me.zhyd.oauth.model.AuthCallback;
import me.zhyd.oauth.model.AuthResponse;
import me.zhyd.oauth.model.AuthUser;
import me.zhyd.oauth.request.AuthRequest;
import me.zhyd.oauth.utils.AuthStateUtils;
import org.springframework.stereotype.Service;

/**
 * 第三方授权服务：基于 JustAuth 实现 GitHub/Gitee 等多平台 OAuth2 登录
 * （对应 Go 版 GitHub OAuth 流程 /auth/github 与 /auth/github/callback 的 Java 侧通用化实现）。
 *
 * <p>流程：authorizeUrl 生成带 state（防 CSRF）的授权跳转地址 → 用户授权后回调携带 code →
 * login 用 code 换取第三方用户信息 {@link AuthUser}，上层可据此创建/关联本地用户并签发 JWT。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthService {

    private final OAuthProperties properties;

    /** 指定 provider 是否已启用且配置完整。 */
    public boolean isEnabled(String provider) {
        if (!properties.isEnabled()) {
            return false;
        }
        OAuthProperties.Provider p = properties.getProviders().get(provider);
        return p != null && notBlank(p.getClientId()) && notBlank(p.getClientSecret());
    }

    /**
     * 构建 provider 对应的 JustAuth AuthRequest。
     * 未配置或平台不支持时抛出 BusinessException(400)。
     */
    public AuthRequest getRequest(String provider) {
        requireConfigured(provider);
        OAuthProperties.Provider p = properties.getProviders().get(provider);
        try {
            return AuthRequestBuilder.builder()
                    .source(provider)
                    .authConfig(AuthConfig.builder()
                            .clientId(p.getClientId())
                            .clientSecret(p.getClientSecret())
                            .redirectUri(p.getRedirectUri())
                            .build())
                    .build();
        } catch (Exception e) {
            log.warn("unsupported oauth provider: {}", provider, e);
            throw BusinessException.badRequest("Unsupported oauth provider: " + provider);
        }
    }

    /** 生成授权跳转地址（自动附带随机 state 防 CSRF）。 */
    public String authorizeUrl(String provider) {
        requireEnabled(provider);
        return getRequest(provider).authorize(AuthStateUtils.createState());
    }

    /** 用回调 code 换取第三方用户信息；失败统一抛 BusinessException(500)。 */
    @SuppressWarnings("unchecked")
    public AuthUser login(String provider, String code, String state) {
        requireEnabled(provider);
        AuthCallback callback = AuthCallback.builder().code(code).state(state).build();
        AuthResponse<AuthUser> response = (AuthResponse<AuthUser>) getRequest(provider).login(callback);
        if (response == null || !response.ok()
                || !(response.getData() instanceof AuthUser authUser)) {
            log.warn("oauth login failed, provider={}, msg={}",
                    provider, response == null ? "no response" : response.getMsg());
            throw BusinessException.serverError("第三方授权登录失败");
        }
        return authUser;
    }

    private void requireEnabled(String provider) {
        if (!isEnabled(provider)) {
            throw BusinessException.badRequest("Unsupported or unconfigured oauth provider: " + provider);
        }
    }

    private void requireConfigured(String provider) {
        OAuthProperties.Provider p = properties.getProviders().get(provider);
        if (p == null || !notBlank(p.getClientId()) || !notBlank(p.getClientSecret())) {
            throw BusinessException.badRequest("Unsupported or unconfigured oauth provider: " + provider);
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
