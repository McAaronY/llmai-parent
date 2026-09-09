package com.yangyun.llmai.auth.oauth;

import com.yangyun.llmai.common.web.BusinessException;
import me.zhyd.oauth.enums.AuthResponseStatus;
import me.zhyd.oauth.model.AuthCallback;
import me.zhyd.oauth.model.AuthResponse;
import me.zhyd.oauth.model.AuthUser;
import me.zhyd.oauth.request.AuthRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

/**
 * {@link OAuthService} 单元测试：第三方授权（JustAuth）配置解析、授权地址生成、
 * code 换用户信息的成功/失败映射。不发起真实网络请求。
 */
class OAuthServiceTest {

    private OAuthProperties properties;

    private OAuthService service;

    @BeforeEach
    void setUp() {
        properties = new OAuthProperties();
        properties.setEnabled(true);
        properties.getProviders().put("github", provider("gh-id", "gh-secret"));
        properties.getProviders().put("gitee", provider("gitee-id", "gitee-secret"));
        service = new OAuthService(properties);
    }

    private static OAuthProperties.Provider provider(String clientId, String clientSecret) {
        OAuthProperties.Provider p = new OAuthProperties.Provider();
        p.setClientId(clientId);
        p.setClientSecret(clientSecret);
        p.setRedirectUri("https://app.example.com/auth/callback");
        return p;
    }

    // ===== isEnabled =====

    @Test
    void isEnabled_checksGlobalSwitchAndProviderConfig() {
        assertThat(service.isEnabled("github")).isTrue();
        assertThat(service.isEnabled("wechat")).isFalse();

        properties.setEnabled(false);
        assertThat(service.isEnabled("github")).isFalse();
    }

    @Test
    void isEnabled_falseWhenCredentialsMissing() {
        properties.getProviders().put("broken", provider(null, null));

        assertThat(service.isEnabled("broken")).isFalse();
    }

    // ===== authorizeUrl =====

    @Test
    void authorizeUrl_buildsGithubAuthorizeEndpoint() {
        String url = service.authorizeUrl("github");

        assertThat(url).startsWith("https://github.com/login/oauth/authorize")
                .contains("client_id=gh-id")
                .contains("redirect_uri=")
                .contains("state=");
    }

    @Test
    void authorizeUrl_buildsGiteeAuthorizeEndpoint() {
        assertThat(service.authorizeUrl("gitee"))
                .startsWith("https://gitee.com/oauth/authorize")
                .contains("client_id=gitee-id");
    }

    @Test
    void authorizeUrl_unconfiguredProvider_throws400() {
        assertThatThrownBy(() -> service.authorizeUrl("unknown"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(400));
    }

    // ===== getRequest =====

    @Test
    void getRequest_platformNotSupportedByJustAuth_throws400() {
        properties.getProviders().put("nosuch-platform", provider("id", "secret"));

        assertThatThrownBy(() -> service.getRequest("nosuch-platform"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(400));
    }

    // ===== login（code 换用户信息） =====

    @Test
    void login_success_returnsThirdPartyUser() {
        AuthUser expected = mock(AuthUser.class);
        OAuthService spy = spyWithStubbedRequest(stubbedResponse(AuthResponseStatus.SUCCESS.getCode(), expected));

        assertThat(spy.login("github", "the-code", "the-state")).isSameAs(expected);
    }

    @Test
    void login_providerRejectsCode_throws500() {
        OAuthService spy = spyWithStubbedRequest(
                stubbedResponse(AuthResponseStatus.FAILURE.getCode(), null));

        assertThatThrownBy(() -> spy.login("github", "bad-code", "state"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(500))
                .hasMessage("第三方授权登录失败");
    }

    @Test
    void login_successWithoutUserData_throws500() {
        OAuthService spy = spyWithStubbedRequest(
                stubbedResponse(AuthResponseStatus.SUCCESS.getCode(), null));

        assertThatThrownBy(() -> spy.login("github", "code", "state"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(500));
    }

    /**
     * 用 Mockito spy 只替换内部构建的 AuthRequest，其余方法走真实逻辑，避免真实 HTTP 调用。
     */
    private OAuthService spyWithStubbedRequest(AuthResponse<AuthUser> response) {
        OAuthService spy = spy(service);
        AuthRequest fakeRequest = mock(AuthRequest.class);
        doReturn(response).when(fakeRequest).login(any(AuthCallback.class));
        doReturn(fakeRequest).when(spy).getRequest("github");
        return spy;
    }

    private AuthResponse<AuthUser> stubbedResponse(int code, AuthUser data) {
        return AuthResponse.<AuthUser>builder()
                .code(code)
                .msg(code == AuthResponseStatus.SUCCESS.getCode() ? "ok" : "denied")
                .data(data)
                .build();
    }
}
