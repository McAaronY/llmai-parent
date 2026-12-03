package com.yangyun.llmai.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.web.BusinessException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** {@link UserService} 单元测试：登录 / 注册 / 存在性校验。 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

  @Mock private UserMapper userMapper;

  @Mock private ApplicationEventPublisher eventPublisher;

  private PasswordEncoder passwordEncoder;

  private UserService userService;

  @BeforeAll
  static void initTableInfo() {
    // 容器外初始化 MyBatis-Plus TableInfo 缓存（LambdaQueryWrapper 解析列名需要）
    TableInfoHelper.initTableInfo(
        new MapperBuilderAssistant(new MybatisConfiguration(), ""), UserEntity.class);
  }

  @BeforeEach
  void setUp() {
    passwordEncoder = new BCryptPasswordEncoder();
    userService = new UserService(userMapper, passwordEncoder, eventPublisher);
  }

  private static UserEntity storedUser(Long id, String username, String rawPassword) {
    UserEntity u = new UserEntity();
    u.setId(id);
    u.setUsername(username);
    u.setPassword(new BCryptPasswordEncoder().encode(rawPassword));
    return u;
  }

  // ===== login =====

  @Test
  void login_success_fillsDefaultRoleWhenBlank() {
    UserEntity stored = storedUser(1L, "alice", "secret");
    when(userMapper.selectOne(any())).thenReturn(stored);

    UserEntity result = userService.login("alice", "secret");

    assertThat(result.getUsername()).isEqualTo("alice");
    assertThat(result.getRole()).isEqualTo("user");
  }

  @Test
  void login_success_keepsExistingRole() {
    UserEntity stored = storedUser(2L, "root", "admin-pass");
    stored.setRole("admin");
    when(userMapper.selectOne(any())).thenReturn(stored);

    assertThat(userService.login("root", "admin-pass").getRole()).isEqualTo("admin");
  }

  @Test
  void login_wrongPassword_throws400() {
    when(userMapper.selectOne(any())).thenReturn(storedUser(1L, "alice", "secret"));

    assertThatThrownBy(() -> userService.login("alice", "bad-password"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
        .hasMessage("Invalid username or password");
  }

  @Test
  void login_userNotFound_throws400() {
    when(userMapper.selectOne(any())).thenReturn(null);

    assertThatThrownBy(() -> userService.login("ghost", "any"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400));
  }

  @Test
  void login_dbError_throws500() {
    when(userMapper.selectOne(any())).thenThrow(new DataAccessResourceFailureException("db down"));

    assertThatThrownBy(() -> userService.login("alice", "secret"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(500))
        .hasMessage("Failed to login");
  }

  // ===== register =====

  @Test
  void register_duplicateUsername_throws400() {
    when(userMapper.selectCount(any())).thenReturn(1L);

    assertThatThrownBy(() -> userService.register("alice", "secret"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
        .hasMessage("用户名已存在");
  }

  @Test
  void register_success_hashesPasswordAndDefaultsRole() {
    when(userMapper.selectCount(any())).thenReturn(0L);
    when(userMapper.insert(any(UserEntity.class))).thenReturn(1);

    userService.register("bob", "secret");

    ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).insert(captor.capture());
    UserEntity saved = captor.getValue();
    assertThat(saved.getUsername()).isEqualTo("bob");
    // 密码必须 bcrypt 哈希，而非明文落库
    assertThat(saved.getPassword()).isNotEqualTo("secret");
    assertThat(passwordEncoder.matches("secret", saved.getPassword())).isTrue();
    assertThat(saved.getRole()).isEqualTo("user");
  }

  @Test
  void register_insertError_throws500() {
    when(userMapper.selectCount(any())).thenReturn(0L);
    when(userMapper.insert(any(UserEntity.class)))
        .thenThrow(new DataAccessResourceFailureException("db down"));

    assertThatThrownBy(() -> userService.register("bob", "secret"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(500))
        .hasMessage("Failed to register user");
  }

  // ===== changePassword =====

  @Test
  void changePassword_success_hashesNewPasswordAndIncrementsVersion() {
    UserEntity stored = storedUser(10L, "carol", "old-pass");
    stored.setPasswordVersion(2);
    when(userMapper.selectOne(any())).thenReturn(stored);
    when(userMapper.updateById(any(UserEntity.class))).thenReturn(1);

    UserEntity result = userService.changePassword("carol", "old-pass", "new-pass-123");

    // 返回的 entity 是同一个对象，password 已是新哈希、version 自增
    ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).updateById(captor.capture());
    UserEntity saved = captor.getValue();
    assertThat(passwordEncoder.matches("new-pass-123", saved.getPassword())).isTrue();
    assertThat(passwordEncoder.matches("old-pass", saved.getPassword())).isFalse();
    assertThat(saved.getPasswordVersion()).isEqualTo(3);
    assertThat(result.getPasswordVersion()).isEqualTo(3);
    // 改密成功后必须发布事件，供登录会话存储清除旧 token
    ArgumentCaptor<PasswordChangedEvent> eventCaptor =
        ArgumentCaptor.forClass(PasswordChangedEvent.class);
    verify(eventPublisher).publishEvent(eventCaptor.capture());
    assertThat(eventCaptor.getValue().userId()).isEqualTo(10L);
    assertThat(eventCaptor.getValue().username()).isEqualTo("carol");
  }

  @Test
  void changePassword_userNotFound_throws400() {
    when(userMapper.selectOne(any())).thenReturn(null);

    assertThatThrownBy(() -> userService.changePassword("ghost", "any", "newpass12"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
        .hasMessage("用户不存在");
  }

  @Test
  void changePassword_wrongOldPassword_throws400() {
    when(userMapper.selectOne(any())).thenReturn(storedUser(10L, "carol", "old-pass"));

    assertThatThrownBy(() -> userService.changePassword("carol", "bad-old", "newpass12"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
        .hasMessage("原密码错误");
    // 关键：原密码错时不应触发 update
    org.mockito.Mockito.verify(userMapper, org.mockito.Mockito.never())
        .updateById(any(UserEntity.class));
  }

  @Test
  void changePassword_nullPasswordVersion_treatedAsZero() {
    UserEntity stored = storedUser(10L, "carol", "old-pass");
    // 模拟 schema 刚补列后该字段为 null
    stored.setPasswordVersion(null);
    when(userMapper.selectOne(any())).thenReturn(stored);
    when(userMapper.updateById(any(UserEntity.class))).thenReturn(1);

    userService.changePassword("carol", "old-pass", "newpass12");

    ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).updateById(captor.capture());
    // null 当作 0 → 自增到 1
    assertThat(captor.getValue().getPasswordVersion()).isEqualTo(1);
  }

  @Test
  void changePassword_updateDbError_throws500() {
    when(userMapper.selectOne(any())).thenReturn(storedUser(10L, "carol", "old-pass"));
    when(userMapper.updateById(any(UserEntity.class)))
        .thenThrow(new DataAccessResourceFailureException("db down"));

    assertThatThrownBy(() -> userService.changePassword("carol", "old-pass", "newpass12"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(500))
        .hasMessage("Failed to change password");
  }

  // ===== findByUsername =====

  @Test
  void findByUsername_returnsEntityWhenFound() {
    UserEntity stored = storedUser(7L, "dave", "pw");
    stored.setRole("admin");
    stored.setPasswordVersion(4);
    when(userMapper.selectOne(any())).thenReturn(stored);

    UserEntity result = userService.findByUsername("dave");

    assertThat(result).isNotNull();
    assertThat(result.getUsername()).isEqualTo("dave");
    assertThat(result.getRole()).isEqualTo("admin");
    assertThat(result.getPasswordVersion()).isEqualTo(4);
  }

  @Test
  void findByUsername_returnsNullWhenAbsent() {
    when(userMapper.selectOne(any())).thenReturn(null);

    assertThat(userService.findByUsername("ghost")).isNull();
  }

  @Test
  void findByUsername_dbError_throws500() {
    when(userMapper.selectOne(any())).thenThrow(new DataAccessResourceFailureException("db down"));

    assertThatThrownBy(() -> userService.findByUsername("alice"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(500))
        .hasMessage("Failed to load user");
  }

  // ===== exists =====

  @Test
  void exists_returnsTrueWhenCountPositive() {
    when(userMapper.selectCount(any())).thenReturn(3L);

    assertThat(userService.exists("alice")).isTrue();
  }

  @Test
  void exists_returnsFalseWhenAbsent() {
    when(userMapper.selectCount(any())).thenReturn(0L);

    assertThat(userService.exists("ghost")).isFalse();
  }

  // ===== 账号状态拦截 =====

  @Test
  void login_disabledAccount_rejectedWith403() {
    UserEntity u = storedUser(1L, "alice", "secret123");
    u.setStatus("disabled");
    when(userMapper.selectOne(any())).thenReturn(u);

    assertThatThrownBy(() -> userService.login("alice", "secret123"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(403))
        .hasMessageContaining("账号已被禁用");
  }

  @Test
  void login_deletedAccount_rejectedAsBadCredentials() {
    UserEntity u = storedUser(1L, "alice#deleted#1", "secret123");
    u.setStatus("deleted");
    when(userMapper.selectOne(any())).thenReturn(u);

    assertThatThrownBy(() -> userService.login("alice#deleted#1", "secret123"))
        .isInstanceOfSatisfying(
            BusinessException.class, ex -> assertThat(ex.getCode()).isEqualTo(400))
        .hasMessage("Invalid username or password");
  }

  @Test
  void login_enabledAccountAllowed() {
    UserEntity u = storedUser(1L, "alice", "secret123");
    u.setStatus("enabled");
    when(userMapper.selectOne(any())).thenReturn(u);

    assertThat(userService.login("alice", "secret123").getUsername()).isEqualTo("alice");
  }
}
