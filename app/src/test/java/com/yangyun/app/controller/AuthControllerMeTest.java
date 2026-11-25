package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.llmai.auth.UserService;
import com.yangyun.llmai.auth.oauth.OAuthService;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.security.JwtService;
import com.yangyun.llmai.common.web.GlobalExceptionHandler;
import com.yangyun.llmai.rbac.service.RbacService;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * {@code GET /api/auth/me} 测试。
 *
 * <p>重点回归：Spring Security 的 {@code MappedJwtClaimSetConverter} 会把 {@code iat/exp} claim 转成 {@link
 * Instant}，若 DTO 只按 {@code Number} 解析，接口会返回 {@code expiresAt=0}。
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerMeTest {

  @Mock private UserService userService;

  @Mock private JwtService jwtService;

  @Mock private OAuthService oauthService;

  @Mock private RbacService rbacService;

  @Mock private LoginSessionStore loginSessionStore;

  private MockMvc mockMvc;

  private final ObjectMapper objectMapper = new ObjectMapper();

  @BeforeEach
  void setUp() {
    AuthController controller =
        new AuthController(userService, jwtService, oauthService, rbacService, loginSessionStore);
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  /** 模拟认证过滤器解析后的登录态：claims 里的 iat/exp 是 Instant。 */
  private static void authenticate(Jwt jwt) {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
  }

  private static UserEntity alice() {
    UserEntity user = new UserEntity();
    user.setId(7L);
    user.setUsername("alice");
    user.setRole("admin");
    user.setPasswordVersion(2);
    return user;
  }

  private JsonNode callMe() throws Exception {
    String body =
        mockMvc
            .perform(get("/api/auth/me"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return objectMapper.readTree(body);
  }

  @Test
  @DisplayName("/me 返回 JWT 的真实签发时间与过期时间")
  void meReturnsIssuedAtAndExpiresAt() throws Exception {
    Instant issuedAt = Instant.ofEpochSecond(1762128000L);
    Instant expiresAt = issuedAt.plusSeconds(7200);
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "HS256")
            .claim("user_id", 7L)
            .claim("username", "alice")
            .issuedAt(issuedAt)
            .expiresAt(expiresAt)
            .build();
    authenticate(jwt);
    when(userService.findByUsername("alice")).thenReturn(alice());

    JsonNode body = callMe();

    assertThat(body.get("code").asInt()).isEqualTo(200);
    JsonNode data = body.get("data");
    assertThat(data.get("userId").asLong()).isEqualTo(7L);
    assertThat(data.get("issuedAt").asLong()).isEqualTo(issuedAt.getEpochSecond());
    assertThat(data.get("expiresAt").asLong()).isEqualTo(expiresAt.getEpochSecond());
  }

  @Test
  @DisplayName("/me 的 expiresAt 必为正数，且晚于 issuedAt")
  void meExpiresAtIsAfterIssuedAt() throws Exception {
    Instant issuedAt = Instant.now();
    Instant expiresAt = issuedAt.plusSeconds(7200);
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "HS256")
            .claim("user_id", 7L)
            .claim("username", "alice")
            .issuedAt(issuedAt)
            .expiresAt(expiresAt)
            .build();
    authenticate(jwt);
    when(userService.findByUsername("alice")).thenReturn(alice());

    JsonNode data = callMe().get("data");

    assertThat(data.get("expiresAt").asLong()).isPositive();
    assertThat(data.get("expiresAt").asLong()).isGreaterThan(data.get("issuedAt").asLong());
  }
}
