package com.yangyun.llmai.auth.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.yangyun.llmai.common.db.entity.UserEntity;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * {@link CurrentUserResponse} 工厂方法单测。
 *
 * <p>覆盖字段映射 / 默认值回落 / 类型容错，验证 DTO 是 controller 与 DB 的稳定契约。
 */
class CurrentUserResponseTest {

  private static UserEntity entity(Long id, String username, String role, Integer pv) {
    UserEntity u = new UserEntity();
    u.setId(id);
    u.setUsername(username);
    u.setRole(role);
    u.setPasswordVersion(pv);
    return u;
  }

  @Test
  void of_usesDbRoleAndPasswordVersion() {
    UserEntity u = entity(10L, "alice", "admin", 3);

    CurrentUserResponse r = CurrentUserResponse.of(u, 10L, 1700000000L, 1700003600L);

    assertThat(r.userId()).isEqualTo(10L);
    assertThat(r.username()).isEqualTo("alice");
    assertThat(r.role()).isEqualTo("admin");
    assertThat(r.passwordVersion()).isEqualTo(3);
    assertThat(r.issuedAt()).isEqualTo(1700000000L);
    assertThat(r.expiresAt()).isEqualTo(1700003600L);
  }

  @Test
  void of_nullRoleFallsBackToUser() {
    UserEntity u = entity(1L, "bob", null, 0);

    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, 0L, 0L);

    assertThat(r.role()).isEqualTo("user");
  }

  @Test
  void of_blankRoleFallsBackToUser() {
    UserEntity u = entity(1L, "bob", "  ", 0);

    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, 0L, 0L);

    assertThat(r.role()).isEqualTo("user");
  }

  @Test
  void of_nullPasswordVersionTreatedAsZero() {
    UserEntity u = entity(1L, "bob", "user", null);

    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, 0L, 0L);

    assertThat(r.passwordVersion()).isEqualTo(0);
  }

  @Test
  void of_dbIdPreferredOverJwtClaim() {
    UserEntity u = entity(99L, "carol", "user", 1);

    // jwtUserId 与 DB id 不一致时，以 DB 为准
    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, 0L, 0L);

    assertThat(r.userId()).isEqualTo(99L);
  }

  @Test
  void of_dbIdNullFallsBackToJwtClaim() {
    UserEntity u = entity(null, "carol", "user", 1);

    CurrentUserResponse r = CurrentUserResponse.of(u, 42L, 0L, 0L);

    assertThat(r.userId()).isEqualTo(42L);
  }

  @Test
  void of_overloadAcceptsIntegerFromJwtClaims() {
    UserEntity u = entity(1L, "bob", "user", 0);
    // jjwt 默认把 iat/exp 序列化成 Date，从 claims Map 取出可能是 Long 或 Integer
    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, 1700000000, 1700003600);

    assertThat(r.issuedAt()).isEqualTo(1700000000L);
    assertThat(r.expiresAt()).isEqualTo(1700003600L);
  }

  @Test
  void of_overload_nullClaimsBecomeZero() {
    UserEntity u = entity(1L, "bob", "user", 0);

    CurrentUserResponse r = CurrentUserResponse.of(u, null, null, null);

    assertThat(r.issuedAt()).isZero();
    assertThat(r.expiresAt()).isZero();
    assertThat(r.userId()).isEqualTo(1L);
  }

  @Test
  void of_overload_acceptsInstantClaimFromSpringSecurity() {
    // Spring Security 的 MappedJwtClaimSetConverter 把 iat/exp 转成 Instant，
    // 之前只判 Number 导致 /auth/me 返回 expiresAt=0
    UserEntity u = entity(1L, "bob", "user", 0);
    Instant issuedAt = Instant.ofEpochSecond(1700000000L);
    Instant expiresAt = Instant.ofEpochSecond(1700003600L);

    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, issuedAt, expiresAt);

    assertThat(r.issuedAt()).isEqualTo(1700000000L);
    assertThat(r.expiresAt()).isEqualTo(1700003600L);
  }

  @Test
  void of_overload_acceptsDateClaim() {
    UserEntity u = entity(1L, "bob", "user", 0);
    java.util.Date issuedAt = java.util.Date.from(Instant.ofEpochSecond(1700000000L));
    java.util.Date expiresAt = java.util.Date.from(Instant.ofEpochSecond(1700003600L));

    CurrentUserResponse r = CurrentUserResponse.of(u, 1L, issuedAt, expiresAt);

    assertThat(r.issuedAt()).isEqualTo(1700000000L);
    assertThat(r.expiresAt()).isEqualTo(1700003600L);
  }

  @Test
  void of_overload_nonNumericClaimBecomesZero() {
    // userId=1L 来自 DB（DB id 优先）；iat/exp 三个 claim 都是非 Number → safeLong 返回 0
    UserEntity u = entity(1L, "bob", "user", 0);

    CurrentUserResponse r = CurrentUserResponse.of(u, "not-a-number", "garbage", new Object());

    // DB id 优先于 claim，所以 userId=1
    assertThat(r.userId()).isEqualTo(1L);
    assertThat(r.issuedAt()).isZero();
    assertThat(r.expiresAt()).isZero();
  }

  @Test
  void of_overload_nonNumericUserIdClaimFallsBackToDb() {
    // DB id 为 null，claim 是非数字 → 两个都拿不到 long，userId 应当为 0
    UserEntity u = entity(null, "bob", "user", 0);

    CurrentUserResponse r = CurrentUserResponse.of(u, "not-a-number", 0L, 0L);

    assertThat(r.userId()).isZero();
  }
}
