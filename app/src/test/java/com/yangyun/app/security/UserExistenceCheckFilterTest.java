package com.yangyun.app.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.auth.LoginSession;
import com.yangyun.app.module.auth.LoginSessionStore;
import com.yangyun.app.module.auth.LoginSessionStoreUnavailableException;
import com.yangyun.llmai.common.db.AccountStatus;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.security.JwtService;
import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** {@link SecurityConfig.UserExistenceCheckFilter} 测试： Redis 会话优先校验、Redis 故障回退数据库、各类 401 分支。 */
@ExtendWith(MockitoExtension.class)
class UserExistenceCheckFilterTest {

  private static final String TOKEN = "jwt-token";
  private static final int PASSWORD_VERSION = 2;

  @Mock private UserMapper userMapper;

  @Mock private LoginSessionStore loginSessionStore;

  private SecurityConfig.UserExistenceCheckFilter filter;
  private MockHttpServletRequest request;
  private MockHttpServletResponse response;
  private MockFilterChain chain;

  @BeforeAll
  static void initTableInfo() {
    // 容器外初始化 MyBatis-Plus TableInfo 缓存（LambdaQueryWrapper 解析列名需要）
    TableInfoHelper.initTableInfo(
        new MapperBuilderAssistant(new MybatisConfiguration(), ""), UserEntity.class);
  }

  @BeforeEach
  void setUp() {
    filter =
        new SecurityConfig.UserExistenceCheckFilter(
            userMapper, new ObjectMapper(), loginSessionStore);
    request = new MockHttpServletRequest("GET", "/api/demo");
    response = new MockHttpServletResponse();
    chain = new MockFilterChain();
  }

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private void authenticate(String issuer, int passwordVersion) {
    Jwt jwt =
        Jwt.withTokenValue(TOKEN)
            .header("alg", "HS256")
            .subject("alice")
            .claim("iss", issuer)
            .claim("user_id", 7L)
            .claim("username", "alice")
            .claim("password_version", passwordVersion)
            .build();
    JwtAuthenticationToken token = new JwtAuthenticationToken(jwt);
    // Spring Security 7 的单参构造不再自动标记为已认证，测试里显式置位
    token.setAuthenticated(true);
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  private static LoginSession sessionWithVersion(int passwordVersion) {
    return new LoginSession(
        7L,
        "alice",
        "admin",
        passwordVersion,
        Instant.now(),
        Instant.now().plusSeconds(3600),
        "10.0.0.1",
        "JUnit");
  }

  private void doFilter() throws Exception {
    // 直接调用内部过滤逻辑，避免 OncePerRequestFilter 的"已执行"属性干扰
    filter.doFilterInternal(request, response, chain);
  }

  // ==================== Redis 会话命中 ====================

  @Test
  @DisplayName("会话命中且版本一致：放行，且完全不查数据库")
  void sessionHit_passesWithoutDatabase() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenReturn(Optional.of(sessionWithVersion(PASSWORD_VERSION)));
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(chain.getRequest()).isNotNull();
    assertThat(response.getStatus()).isEqualTo(200);
    verifyNoInteractions(userMapper);
  }

  @Test
  @DisplayName("会话不存在：401 Session expired，不查数据库")
  void sessionMissing_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN)).thenReturn(Optional.empty());
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("Session expired");
    assertThat(chain.getRequest()).isNull();
    verifyNoInteractions(userMapper);
  }

  @Test
  @DisplayName("会话版本与 token 版本不一致：401 Password changed")
  void sessionVersionMismatch_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenReturn(Optional.of(sessionWithVersion(PASSWORD_VERSION + 1)));
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("Password changed");
    assertThat(chain.getRequest()).isNull();
  }

  // ==================== Redis 故障回退数据库 ====================

  @Test
  @DisplayName("Redis 不可用但数据库校验通过：放行")
  void redisDown_fallsBackToDatabase() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenThrow(new LoginSessionStoreUnavailableException("down", new RuntimeException("down")));
    UserEntity dbUser = new UserEntity();
    dbUser.setStatus(AccountStatus.ENABLED);
    dbUser.setPasswordVersion(PASSWORD_VERSION);
    when(userMapper.selectOne(any())).thenReturn(dbUser);
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(chain.getRequest()).isNotNull();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @Test
  @DisplayName("Redis 不可用且数据库中用户已删除：401 User does not exist")
  void redisDown_userRemoved_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenThrow(new LoginSessionStoreUnavailableException("down", new RuntimeException("down")));
    when(userMapper.selectOne(any())).thenReturn(null);
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("User does not exist");
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  @DisplayName("Redis 不可用且账号已被禁用：401（禁用必须立即生效，不能只靠 Redis 清理会话）")
  void redisDown_userDisabled_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenThrow(new LoginSessionStoreUnavailableException("down", new RuntimeException("down")));
    UserEntity dbUser = new UserEntity();
    dbUser.setStatus(AccountStatus.DISABLED);
    dbUser.setPasswordVersion(PASSWORD_VERSION);
    when(userMapper.selectOne(any())).thenReturn(dbUser);
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("Account disabled");
    assertThat(chain.getRequest()).isNull();
  }

  @Test
  @DisplayName("Redis 不可用且账号已逻辑删除：401")
  void redisDown_userDeletedStatus_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenThrow(new LoginSessionStoreUnavailableException("down", new RuntimeException("down")));
    UserEntity dbUser = new UserEntity();
    dbUser.setStatus(AccountStatus.DELETED);
    dbUser.setPasswordVersion(PASSWORD_VERSION);
    when(userMapper.selectOne(any())).thenReturn(dbUser);
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("Account disabled");
  }

  @Test
  @DisplayName("Redis 不可用且数据库版本已变更：401 Password changed")
  void redisDown_passwordChanged_rejected() throws Exception {
    when(loginSessionStore.find(TOKEN))
        .thenThrow(new LoginSessionStoreUnavailableException("down", new RuntimeException("down")));
    UserEntity dbUser = new UserEntity();
    dbUser.setStatus(AccountStatus.ENABLED);
    dbUser.setPasswordVersion(PASSWORD_VERSION + 1);
    when(userMapper.selectOne(any())).thenReturn(dbUser);
    authenticate(JwtService.ISSUER, PASSWORD_VERSION);

    doFilter();

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getContentAsString()).contains("Password changed");
  }

  // ==================== 其他 ====================

  @Test
  @DisplayName("非 go-web-server 签发的历史 token：不受会话校验约束，直接放行")
  void foreignIssuer_passes() throws Exception {
    authenticate("legacy-ai", PASSWORD_VERSION);

    doFilter();

    assertThat(chain.getRequest()).isNotNull();
    verifyNoInteractions(loginSessionStore, userMapper);
  }

  @Test
  @DisplayName("未认证请求：直接放行，由 Security 统一返回 401")
  void anonymous_passes() throws Exception {
    doFilter();

    assertThat(chain.getRequest()).isNotNull();
    verifyNoInteractions(loginSessionStore, userMapper);
  }
}
