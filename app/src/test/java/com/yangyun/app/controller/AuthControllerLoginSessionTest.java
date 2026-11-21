package com.yangyun.app.controller;

import java.time.Instant;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.auth.LoginSession;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.llmai.auth.UserService;
import com.yangyun.llmai.auth.oauth.OAuthService;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.security.JwtService;
import com.yangyun.llmai.common.web.GlobalExceptionHandler;
import com.yangyun.llmai.rbac.service.RbacService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * {@link AuthController} 登录会话相关测试：登录成功写 Redis、登出删会话。
 *
 * <p>用 standalone MockMvc 而不是 {@code @WebMvcTest}：切片会连带加载 llmai-agent 的
 * {@code @Configuration}（Todo/Subagent 等），依赖链与本次改动无关，standalone 更聚焦。</p>
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerLoginSessionTest {

    private static final String LOGIN_JSON =
            "{\"username\":\"alice\",\"password\":\"secret\"}";

    @Mock
    private UserService userService;

    @Mock
    private JwtService jwtService;

    @Mock
    private OAuthService oauthService;

    @Mock
    private RbacService rbacService;

    @Mock
    private LoginSessionStore loginSessionStore;

    private MockMvc mockMvc;

    /** 仅用于解析响应文本做断言 */
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        AuthController controller = new AuthController(
                userService, jwtService, oauthService, rbacService, loginSessionStore);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static UserEntity alice() {
        UserEntity user = new UserEntity();
        user.setId(7L);
        user.setUsername("alice");
        user.setRole("admin");
        user.setPasswordVersion(2);
        return user;
    }

    @Test
    @DisplayName("登录成功：把登录信息写入 Redis 会话（含 IP 与 UA）")
    void login_writesLoginSession() throws Exception {
        when(userService.login("alice", "secret")).thenReturn(alice());
        when(rbacService.listUserRoleCodes(7L)).thenReturn(Set.of("ops"));
        when(jwtService.generate(eq(7L), eq("alice"), eq("admin"), eq(Set.of("ops")), eq(2)))
                .thenReturn("jwt-token");

        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType("application/json")
                        .header("X-Forwarded-For", "10.1.2.3, 172.16.0.1")
                        .header("User-Agent", "JUnit/5")
                        .content(LOGIN_JSON))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("code").asInt()).isEqualTo(200);
        assertThat(json.at("/data/token").asText()).isEqualTo("jwt-token");

        ArgumentCaptor<LoginSession> captor = ArgumentCaptor.forClass(LoginSession.class);
        verify(loginSessionStore).save(captor.capture(), eq("jwt-token"));
        LoginSession session = captor.getValue();
        assertThat(session.userId()).isEqualTo(7L);
        assertThat(session.username()).isEqualTo("alice");
        assertThat(session.role()).isEqualTo("admin");
        assertThat(session.passwordVersion()).isEqualTo(2);
        // 反向代理场景取 X-Forwarded-For 首个地址
        assertThat(session.clientIp()).isEqualTo("10.1.2.3");
        assertThat(session.userAgent()).isEqualTo("JUnit/5");
        // 会话过期时间应与 JWT 有效期（2 小时）对齐
        assertThat(session.expiresAt()).isAfter(Instant.now().plusSeconds(7000));
    }

    @Test
    @DisplayName("超长 User-Agent 会被截断，避免撑大 Redis 值")
    void login_truncatesUserAgent() throws Exception {
        when(userService.login("alice", "secret")).thenReturn(alice());
        when(rbacService.listUserRoleCodes(7L)).thenReturn(Set.of());
        when(jwtService.generate(eq(7L), eq("alice"), eq("admin"), eq(Set.of()), eq(2)))
                .thenReturn("jwt-token");
        String longUserAgent = "U".repeat(600);

        mockMvc.perform(post("/api/auth/login")
                .contentType("application/json")
                .header("User-Agent", longUserAgent)
                .content(LOGIN_JSON));

        ArgumentCaptor<LoginSession> captor = ArgumentCaptor.forClass(LoginSession.class);
        verify(loginSessionStore).save(captor.capture(), eq("jwt-token"));
        assertThat(captor.getValue().userAgent()).hasSize(256);
    }

    @Test
    @DisplayName("登出：删除当前 token 对应的会话")
    void logout_deletesSession() throws Exception {
        Jwt jwt = Jwt.withTokenValue("jwt-token")
                .header("alg", "HS256")
                .subject("alice")
                .claim("username", "alice")
                .build();
        JwtAuthenticationToken token = new JwtAuthenticationToken(jwt);
        token.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(token);

        String body = mockMvc.perform(post("/api/auth/logout"))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("code").asInt()).isEqualTo(200);
        assertThat(json.get("message").asText()).isEqualTo("已退出登录");
        verify(loginSessionStore).delete("jwt-token");
    }
}