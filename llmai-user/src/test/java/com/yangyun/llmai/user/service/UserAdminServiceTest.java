package com.yangyun.llmai.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.entity.UserProfileEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.db.mapper.UserProfileMapper;
import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.event.UserStatusChangedEvent;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.user.dto.UserDtos;
import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** {@link UserAdminService} 单元测试：增删查改、启用禁用、敏感字段加解密、默认密码。 */
@ExtendWith(MockitoExtension.class)
class UserAdminServiceTest {

  @Mock private UserMapper userMapper;
  @Mock private UserProfileMapper userProfileMapper;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private AesCipher aesCipher;

  private PasswordEncoder passwordEncoder;
  private UserAdminService service;

  @BeforeAll
  static void initTableInfo() {
    // 容器外初始化 MyBatis-Plus TableInfo 缓存（LambdaQueryWrapper 解析列名需要）
    TableInfoAssistant.init();
  }

  @BeforeEach
  void setUp() {
    passwordEncoder = new BCryptPasswordEncoder();
    service =
        new UserAdminService(
            userMapper, userProfileMapper, passwordEncoder, eventPublisher, aesCipher);
  }

  private static UserEntity user(Long id, String username, String status) {
    UserEntity u = new UserEntity();
    u.setId(id);
    u.setUsername(username);
    u.setRole(UserAdminService.ROLE_USER);
    u.setStatus(status);
    u.setPasswordVersion(0);
    return u;
  }

  private static UserProfileEntity profile(Long id, Long userId) {
    UserProfileEntity p = new UserProfileEntity();
    p.setId(id);
    p.setUserId(userId);
    p.setDeleted(0);
    return p;
  }

  // ==================== 新建 ====================

  @Test
  @DisplayName("新建用户：使用默认密码 12345、默认角色 user、默认状态 enabled，并创建资料行")
  void createUsesDefaults() {
    UserDtos.CreateUserRequest req = new UserDtos.CreateUserRequest();
    req.setUsername("alice");
    req.setPosition("工程师");
    req.setSalary(new BigDecimal("12000.00"));
    req.setRecruitSource("social");

    when(userMapper.exists(any())).thenReturn(false);
    when(userMapper.insert(any(UserEntity.class)))
        .thenAnswer(
            inv -> {
              inv.getArgument(0, UserEntity.class).setId(9L);
              return 1;
            });

    Long id = service.createUser(req);

    ArgumentCaptor<UserEntity> userCaptor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).insert(userCaptor.capture());
    UserEntity saved = userCaptor.getValue();
    assertThat(id).isEqualTo(9L);
    assertThat(saved.getUsername()).isEqualTo("alice");
    assertThat(saved.getRole()).isEqualTo(UserAdminService.ROLE_USER);
    assertThat(saved.getStatus()).isEqualTo(UserAdminService.STATUS_ENABLED);
    assertThat(passwordEncoder.matches("12345", saved.getPassword())).isTrue();

    ArgumentCaptor<UserProfileEntity> profileCaptor =
        ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).insert(profileCaptor.capture());
    UserProfileEntity savedProfile = profileCaptor.getValue();
    assertThat(savedProfile.getUserId()).isEqualTo(9L);
    assertThat(savedProfile.getPosition()).isEqualTo("工程师");
    assertThat(savedProfile.getSalary()).isEqualByComparingTo("12000.00");
    assertThat(savedProfile.getRecruitSource()).isEqualTo("social");
    assertThat(savedProfile.getDeleted()).isZero();
  }

  @Test
  @DisplayName("新建用户：用户名已存在时拒绝，且不写库")
  void createRejectsDuplicateUsername() {
    UserDtos.CreateUserRequest req = new UserDtos.CreateUserRequest();
    req.setUsername("alice");
    when(userMapper.exists(any())).thenReturn(true);

    assertThatThrownBy(() -> service.createUser(req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("用户名已存在");
    verify(userMapper, never()).insert(any(UserEntity.class));
  }

  @Test
  @DisplayName("新建用户：身份证与银行卡加密落库，不存明文")
  void createEncryptsSensitiveFields() {
    UserDtos.CreateUserRequest req = new UserDtos.CreateUserRequest();
    req.setUsername("bob");
    req.setIdCard("110101199001011234");
    req.setBankCard("6222021234567890123");

    when(userMapper.exists(any())).thenReturn(false);
    when(aesCipher.encrypt("110101199001011234")).thenReturn("ENC_ID");
    when(aesCipher.encrypt("6222021234567890123")).thenReturn("ENC_BANK");

    service.createUser(req);

    ArgumentCaptor<UserProfileEntity> captor = ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).insert(captor.capture());
    assertThat(captor.getValue().getIdCard()).isEqualTo("ENC_ID");
    assertThat(captor.getValue().getBankCard()).isEqualTo("ENC_BANK");
  }

  // ==================== 更新 ====================

  @Test
  @DisplayName("更新用户：只更新传入字段，未传字段保持原值")
  void updateOnlyTouchesProvidedFields() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    UserProfileEntity existing = profile(5L, 1L);
    existing.setRealName("张三");
    existing.setPosition("工程师");
    when(userProfileMapper.selectOne(any())).thenReturn(existing);

    UserDtos.UpdateUserRequest req = new UserDtos.UpdateUserRequest();
    req.setPosition("高级工程师");

    service.updateUser(1L, req);

    ArgumentCaptor<UserProfileEntity> captor = ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).updateById(captor.capture());
    assertThat(captor.getValue().getPosition()).isEqualTo("高级工程师");
    assertThat(captor.getValue().getRealName()).isEqualTo("张三");
  }

  @Test
  @DisplayName("更新用户：用户不存在时抛 404")
  void updateMissingUserThrowsNotFound() {
    when(userMapper.selectById(99L)).thenReturn(null);

    assertThatThrownBy(() -> service.updateUser(99L, new UserDtos.UpdateUserRequest()))
        .isInstanceOf(BusinessException.class)
        .extracting("code")
        .isEqualTo(404);
  }

  @Test
  @DisplayName("更新用户：历史账号无资料行时自动补建")
  void updateCreatesProfileForLegacyUser() {
    when(userMapper.selectById(2L)).thenReturn(user(2L, "legacy", "enabled"));
    when(userProfileMapper.selectOne(any())).thenReturn(null);

    UserDtos.UpdateUserRequest req = new UserDtos.UpdateUserRequest();
    req.setPhone("13800138000");

    service.updateUser(2L, req);

    ArgumentCaptor<UserProfileEntity> captor = ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).insert(captor.capture());
    assertThat(captor.getValue().getUserId()).isEqualTo(2L);
    assertThat(captor.getValue().getPhone()).isEqualTo("13800138000");
    assertThat(captor.getValue().getDeleted()).isZero();
  }

  // ==================== 启用 / 禁用 ====================

  @Test
  @DisplayName("禁用用户：更新状态并发布事件（用于强制下线）")
  void disablePublishesEvent() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));

    service.updateStatus(1L, UserAdminService.STATUS_DISABLED);

    ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).updateById(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("disabled");
    verify(eventPublisher).publishEvent(new UserStatusChangedEvent(1L, "alice", "disabled"));
  }

  @Test
  @DisplayName("状态非法：拒绝")
  void updateStatusRejectsIllegalValue() {
    assertThatThrownBy(() -> service.updateStatus(1L, "deleted"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("状态不合法");
  }

  @Test
  @DisplayName("状态未变化：不写库、不发事件")
  void updateStatusNoopWhenSame() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));

    service.updateStatus(1L, UserAdminService.STATUS_ENABLED);

    verify(userMapper, never()).updateById(any(UserEntity.class));
    verify(eventPublisher, never()).publishEvent(any());
  }

  // ==================== 删除 ====================

  @Test
  @DisplayName("删除用户：资料置 deleted=1、账号改名占用并发布下线事件")
  void deleteIsLogical() {
    when(userMapper.selectById(3L)).thenReturn(user(3L, "carol", "enabled"));
    when(userProfileMapper.selectOne(any())).thenReturn(profile(8L, 3L));

    service.deleteUser(3L);

    ArgumentCaptor<UserProfileEntity> profileCaptor =
        ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).updateById(profileCaptor.capture());
    assertThat(profileCaptor.getValue().getDeleted()).isEqualTo(1);
    verify(userMapper, never()).deleteById(any(Long.class));

    ArgumentCaptor<UserEntity> userCaptor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).updateById(userCaptor.capture());
    assertThat(userCaptor.getValue().getStatus()).isEqualTo("deleted");
    assertThat(userCaptor.getValue().getUsername()).isEqualTo("carol#deleted#3");
    verify(eventPublisher).publishEvent(new UserStatusChangedEvent(3L, "carol", "deleted"));
  }

  // ==================== 重置密码 ====================

  @Test
  @DisplayName("重置密码：新密码 bcrypt 落库并自增 passwordVersion、发布改密事件")
  void resetPasswordIncrementsVersion() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));

    service.resetPassword(1L, "newSecret");

    ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
    verify(userMapper).updateById(captor.capture());
    assertThat(passwordEncoder.matches("newSecret", captor.getValue().getPassword())).isTrue();
    assertThat(captor.getValue().getPasswordVersion()).isEqualTo(1);
    verify(eventPublisher).publishEvent(new PasswordChangedEvent(1L, "alice"));
  }

  // ==================== 查询 ====================

  @Test
  @DisplayName("详情：身份证与银行卡返回脱敏值")
  void detailMasksSensitiveFields() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    UserProfileEntity p = profile(5L, 1L);
    p.setIdCard("ENC_ID");
    p.setBankCard("ENC_BANK");
    p.setSalary(new BigDecimal("20000.00"));
    when(userProfileMapper.selectOne(any())).thenReturn(p);
    when(aesCipher.decrypt("ENC_ID")).thenReturn("110101199001011234");
    when(aesCipher.decrypt("ENC_BANK")).thenReturn("6222021234567890123");

    UserDtos.UserResponse resp = service.getUserDetail(1L);

    assertThat(resp.getUsername()).isEqualTo("alice");
    assertThat(resp.getIdCard()).isEqualTo("1101**********1234");
    assertThat(resp.getBankCard()).isEqualTo("6222***********0123");
    assertThat(resp.getSalary()).isEqualByComparingTo("20000.00");
  }

  @Test
  @DisplayName("详情：敏感字段解密失败时返回全掩码，不影响接口")
  void detailMasksWhenDecryptFails() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    UserProfileEntity p = profile(5L, 1L);
    p.setIdCard("BROKEN");
    when(userProfileMapper.selectOne(any())).thenReturn(p);
    when(aesCipher.decrypt("BROKEN")).thenThrow(new IllegalArgumentException("填充数据非法"));

    assertThat(service.getUserDetail(1L).getIdCard()).isEqualTo("****");
  }

  @Test
  @DisplayName("列表：按职位过滤命中 0 条时直接返回空页，不再查用户表")
  void listWithUnmatchedPositionReturnsEmptyPage() {
    when(userProfileMapper.selectList(any())).thenReturn(List.of());

    PageResult<UserDtos.UserResponse> result =
        service.listUsers(1, 20, null, null, null, "架构师", null);

    assertThat(result.getRecords()).isEmpty();
    assertThat(result.getTotal()).isZero();
    verify(userMapper, never()).selectPage(any(), any());
  }

  @Test
  @DisplayName("列表：批量加载资料并组装响应（不出现 N+1 查询）")
  void listLoadsProfilesInBatch() {
    Page<UserEntity> pageResult = new Page<>(1, 20);
    pageResult.setRecords(List.of(user(1L, "alice", "enabled")));
    pageResult.setTotal(1);
    when(userMapper.selectPage(any(), any())).thenReturn(pageResult);
    UserProfileEntity p = profile(5L, 1L);
    p.setPosition("工程师");
    when(userProfileMapper.selectList(any())).thenReturn(List.of(p));

    PageResult<UserDtos.UserResponse> result =
        service.listUsers(1, 20, null, null, null, "工程师", null);

    assertThat(result.getRecords()).hasSize(1);
    assertThat(result.getRecords().get(0).getPosition()).isEqualTo("工程师");
    assertThat(result.getTotal()).isEqualTo(1);
  }

  // ==================== 自助接口 ====================

  @Test
  @DisplayName("自助查看：返回本人信息，身份证脱敏")
  void getMyProfileReturnsOwnData() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    UserProfileEntity p = profile(5L, 1L);
    p.setIdCard("ENC_ID");
    p.setPhone("13800138000");
    when(userProfileMapper.selectOne(any())).thenReturn(p);
    when(aesCipher.decrypt("ENC_ID")).thenReturn("110101199001011234");

    UserDtos.UserResponse resp = service.getMyProfile(1L);

    assertThat(resp.getUsername()).isEqualTo("alice");
    assertThat(resp.getPhone()).isEqualTo("13800138000");
    assertThat(resp.getIdCard()).isEqualTo("1101**********1234");
  }

  @Test
  @DisplayName("自助修改：只写联系方式与简历，不触碰工资/职位/招聘来源")
  void updateMyProfileTouchesOnlySelfEditableFields() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    UserProfileEntity existing = profile(5L, 1L);
    existing.setSalary(new BigDecimal("20000.00"));
    existing.setPosition("工程师");
    existing.setRecruitSource("social");
    when(userProfileMapper.selectOne(any())).thenReturn(existing);

    UserDtos.UpdateSelfRequest req = new UserDtos.UpdateSelfRequest();
    req.setPhone("13900139000");
    req.setEmail("alice@example.com");
    req.setResumeMarkdown("# 我的简历");

    service.updateMyProfile(1L, req);

    ArgumentCaptor<UserProfileEntity> captor = ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).updateById(captor.capture());
    UserProfileEntity saved = captor.getValue();
    assertThat(saved.getPhone()).isEqualTo("13900139000");
    assertThat(saved.getEmail()).isEqualTo("alice@example.com");
    assertThat(saved.getResumeMarkdown()).isEqualTo("# 我的简历");
    // 人事字段保持原值，本人无法自改
    assertThat(saved.getSalary()).isEqualByComparingTo("20000.00");
    assertThat(saved.getPosition()).isEqualTo("工程师");
    assertThat(saved.getRecruitSource()).isEqualTo("social");
  }

  @Test
  @DisplayName("自助修改：历史账号无档案行时补建")
  void updateMyProfileCreatesProfileWhenAbsent() {
    when(userMapper.selectById(2L)).thenReturn(user(2L, "legacy", "enabled"));
    when(userProfileMapper.selectOne(any())).thenReturn(null);

    UserDtos.UpdateSelfRequest req = new UserDtos.UpdateSelfRequest();
    req.setEmail("legacy@example.com");

    service.updateMyProfile(2L, req);

    ArgumentCaptor<UserProfileEntity> captor = ArgumentCaptor.forClass(UserProfileEntity.class);
    verify(userProfileMapper).insert(captor.capture());
    assertThat(captor.getValue().getUserId()).isEqualTo(2L);
    assertThat(captor.getValue().getEmail()).isEqualTo("legacy@example.com");
    assertThat(captor.getValue().getDeleted()).isZero();
  }

  @Test
  @DisplayName("自助修改：无任何字段变更时不写库")
  void updateMyProfileNoopWhenNothingProvided() {
    when(userMapper.selectById(1L)).thenReturn(user(1L, "alice", "enabled"));
    when(userProfileMapper.selectOne(any())).thenReturn(profile(5L, 1L));

    service.updateMyProfile(1L, new UserDtos.UpdateSelfRequest());

    verify(userProfileMapper, never()).updateById(any(UserProfileEntity.class));
    verify(userProfileMapper, never()).insert(any(UserProfileEntity.class));
  }

  @Test
  @DisplayName("自助修改：用户不存在时 404")
  void updateMyProfileMissingUserThrowsNotFound() {
    when(userMapper.selectById(99L)).thenReturn(null);

    assertThatThrownBy(() -> service.updateMyProfile(99L, new UserDtos.UpdateSelfRequest()))
        .isInstanceOf(BusinessException.class)
        .extracting("code")
        .isEqualTo(404);
  }

  /** TableInfo 初始化辅助（容器外运行 LambdaQueryWrapper 需要）。 */
  private static final class TableInfoAssistant {
    private TableInfoAssistant() {}

    static void init() {
      MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
      TableInfoHelper.initTableInfo(assistant, UserEntity.class);
      TableInfoHelper.initTableInfo(assistant, UserProfileEntity.class);
    }
  }
}
