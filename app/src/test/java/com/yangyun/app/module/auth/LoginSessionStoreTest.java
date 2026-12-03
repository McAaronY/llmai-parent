package com.yangyun.app.module.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.event.UserStatusChangedEvent;
import com.yangyun.llmai.common.security.JwtService;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;

/** {@link LoginSessionStore} 单元测试：会话读写、登出、改密清理、Redis 故障降级。 */
@ExtendWith(MockitoExtension.class)
class LoginSessionStoreTest {

  private static final String TOKEN = "header.payload.signature";
  private static final String TOKEN_HASH = LoginSessionStore.tokenHash(TOKEN);
  private static final String SESSION_KEY = "llmai:login:session:" + TOKEN_HASH;
  private static final String USER_INDEX_KEY = "llmai:login:user:7";
  private static final Duration SESSION_TTL = Duration.ofSeconds(JwtService.EXPIRE_SECONDS);

  @Mock private RedisTemplate<String, Object> redisTemplate;

  @Mock private ValueOperations<String, Object> valueOperations;

  @Mock private SetOperations<String, Object> setOperations;

  private LoginSessionStore store;

  @BeforeEach
  void setUp() {
    store = new LoginSessionStore(redisTemplate);
    // 非全部用例都用到两个 ops，用 lenient 避免严格桩报 UnnecessaryStubbing
    lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    lenient().when(redisTemplate.opsForSet()).thenReturn(setOperations);
  }

  private static LoginSession newSession() {
    return new LoginSession(
        7L,
        "alice",
        "admin",
        2,
        Instant.parse("2026-08-29T10:00:00Z"),
        Instant.parse("2026-08-29T12:00:00Z"),
        "10.0.0.1",
        "JUnit/5");
  }

  // ==================== 写入 ====================

  @Test
  @DisplayName("登录成功：会话与用户索引都写入，TTL 与 JWT 一致")
  void save_writesSessionAndUserIndex() {
    LoginSession session = newSession();

    store.save(session, TOKEN);

    verify(valueOperations).set(SESSION_KEY, session, SESSION_TTL);
    verify(setOperations).add(USER_INDEX_KEY, TOKEN_HASH);
    verify(redisTemplate).expire(USER_INDEX_KEY, SESSION_TTL);
  }

  @Test
  @DisplayName("Redis 写入失败不影响登录（只记 WARN）")
  void save_redisDown_doesNotThrow() {
    doThrow(new RedisConnectionFailureException("connection timed out"))
        .when(valueOperations)
        .set(anyString(), any(), any(Duration.class));

    assertThatCode(() -> store.save(newSession(), TOKEN)).doesNotThrowAnyException();
  }

  @Test
  @DisplayName("token 为空或 userId 为空：拒绝写入，避免脏 key")
  void save_invalidArgument() {
    assertThatThrownBy(() -> store.save(newSession(), " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> store.save(null, TOKEN)).isInstanceOf(IllegalArgumentException.class);
  }

  // ==================== 读取 ====================

  @Test
  @DisplayName("会话命中：返回会话内容")
  void find_hit() {
    LoginSession session = newSession();
    when(valueOperations.get(SESSION_KEY)).thenReturn(session);

    Optional<LoginSession> found = store.find(TOKEN);

    assertThat(found).contains(session);
  }

  @Test
  @DisplayName("会话不存在：返回 empty（视为已登出/已过期）")
  void find_miss() {
    when(valueOperations.get(SESSION_KEY)).thenReturn(null);

    assertThat(store.find(TOKEN)).isEmpty();
  }

  @Test
  @DisplayName("空 token：不访问 Redis，直接 empty")
  void find_blankToken() {
    assertThat(store.find("")).isEmpty();
    verify(valueOperations, never()).get(anyString());
  }

  @Test
  @DisplayName("Redis 不可用：抛 LoginSessionStoreUnavailableException 供调用方降级")
  void find_redisDown_throwsUnavailable() {
    when(valueOperations.get(anyString()))
        .thenThrow(new RedisConnectionFailureException("connection timed out"));

    assertThatThrownBy(() -> store.find(TOKEN))
        .isInstanceOf(LoginSessionStoreUnavailableException.class)
        .hasCauseInstanceOf(RedisConnectionFailureException.class);
  }

  // ==================== 登出 ====================

  @Test
  @DisplayName("登出：删除会话 key 并从用户索引移除")
  void delete_removesSessionAndIndexMember() {
    when(valueOperations.get(SESSION_KEY)).thenReturn(newSession());

    store.delete(TOKEN);

    verify(redisTemplate).delete(SESSION_KEY);
    verify(setOperations).remove(USER_INDEX_KEY, TOKEN_HASH);
  }

  @Test
  @DisplayName("登出时 Redis 不可用：不抛异常")
  void delete_redisDown_doesNotThrow() {
    when(valueOperations.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));

    assertThatCode(() -> store.delete(TOKEN)).doesNotThrowAnyException();
  }

  // ==================== 改密清理 ====================

  @Test
  @DisplayName("改密事件：删除该用户全部会话与索引")
  void onPasswordChanged_removesAllSessions() {
    Set<Object> hashes = new LinkedHashSet<>(List.of("h1", "h2"));
    when(setOperations.members(USER_INDEX_KEY)).thenReturn(hashes);

    store.onPasswordChanged(new PasswordChangedEvent(7L, "alice"));

    verify(redisTemplate).delete("llmai:login:session:h1");
    verify(redisTemplate).delete("llmai:login:session:h2");
    verify(redisTemplate).delete(USER_INDEX_KEY);
  }

  @Test
  @DisplayName("改密清理时 Redis 不可用：不抛异常（passwordVersion 仍是兜底）")
  void onPasswordChanged_redisDown_doesNotThrow() {
    when(setOperations.members(anyString())).thenThrow(new RedisConnectionFailureException("down"));

    assertThatCode(() -> store.onPasswordChanged(new PasswordChangedEvent(7L, "alice")))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("用户没有任何会话时：仍删除索引 key，不报错")
  void onPasswordChanged_withoutSessions() {
    when(setOperations.members(USER_INDEX_KEY)).thenReturn(null);

    store.onPasswordChanged(new PasswordChangedEvent(7L, "alice"));

    verify(redisTemplate).delete(USER_INDEX_KEY);
  }

  // ==================== 账号禁用清理 ====================

  @Test
  @DisplayName("禁用事件：清除该用户全部会话（立即下线）")
  void onUserStatusChanged_disabled_removesAllSessions() {
    Set<Object> hashes = new LinkedHashSet<>(List.of("h1"));
    when(setOperations.members(USER_INDEX_KEY)).thenReturn(hashes);

    store.onUserStatusChanged(new UserStatusChangedEvent(7L, "alice", "disabled"));

    verify(redisTemplate).delete("llmai:login:session:h1");
    verify(redisTemplate).delete(USER_INDEX_KEY);
  }

  @Test
  @DisplayName("启用事件：无需清理会话")
  void onUserStatusChanged_enabled_doesNothing() {
    store.onUserStatusChanged(new UserStatusChangedEvent(7L, "alice", "enabled"));

    verify(redisTemplate, never()).delete(anyString());
  }

  // ==================== token 哈希 ====================

  @Test
  @DisplayName("token 哈希：同 token 稳定、长度 32、不同 token 不同哈希")
  void tokenHash_isStableAndShort() {
    assertThat(LoginSessionStore.tokenHash(TOKEN)).hasSize(32);
    assertThat(LoginSessionStore.tokenHash(TOKEN)).isEqualTo(TOKEN_HASH);
    assertThat(LoginSessionStore.tokenHash(TOKEN + "x")).isNotEqualTo(TOKEN_HASH);
  }
}
