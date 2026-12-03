package com.yangyun.llmai.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.AccountStatus;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.entity.UserProfileEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.db.mapper.UserProfileMapper;
import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.event.UserStatusChangedEvent;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.user.dto.UserDtos;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户管理服务（后台管理用，增删查改 + 启用/禁用 + 员工资料）。
 *
 * <p>涉及两张表：{@code users}（账号、角色、状态）与 {@code user_profiles}（员工档案），一对一。
 *
 * <p><b>删除语义</b>：逻辑删除。{@code user_profiles.deleted = 1} 保留档案痕迹，{@code users.status = 'deleted'}
 * 占据用户名（避免同名账号复活后继承历史角色与档案）。已删除用户不可登录。
 *
 * <p><b>敏感字段</b>：身份证与银行卡落库前用 {@link AesCipher} 加密，查询时解密后脱敏输出。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserAdminService {

  /** 账号状态：启用。 */
  public static final String STATUS_ENABLED = AccountStatus.ENABLED;

  /** 账号状态：禁用。 */
  public static final String STATUS_DISABLED = AccountStatus.DISABLED;

  /** 账号状态：已删除（逻辑删除标记，与 user_profiles.deleted=1 同步）。 */
  public static final String STATUS_DELETED = AccountStatus.DELETED;

  /** 内置超管角色。 */
  public static final String ROLE_ADMIN = "admin";

  /** 内置普通用户角色。 */
  public static final String ROLE_USER = "user";

  /** 管理员新建用户时的默认初始密码，登录后应提示用户自行修改。 */
  public static final String DEFAULT_PASSWORD = "12345";

  /** 逻辑删除标记：正常。 */
  private static final int NOT_DELETED = 0;

  /** 逻辑删除标记：已删除。 */
  private static final int DELETED = 1;

  /** 脱敏保留的首尾字符数。 */
  private static final int MASK_KEEP_HEAD = 4;

  private static final int MASK_KEEP_TAIL = 4;

  private final UserMapper userMapper;
  private final UserProfileMapper userProfileMapper;
  private final PasswordEncoder passwordEncoder;
  private final ApplicationEventPublisher eventPublisher;
  private final AesCipher aesCipher;

  /**
   * 新建用户：创建账号（默认密码 12345）+ 同时创建资料档案。
   *
   * @param req 新建请求
   * @return 新用户 ID
   * @throws BusinessException 400 用户名已存在 / 参数非法；500 数据库异常
   */
  @Transactional
  public Long createUser(UserDtos.CreateUserRequest req) {
    String username = req.getUsername().trim();
    if (userMapper.exists(
        new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username))) {
      throw BusinessException.badRequest("用户名已存在：" + username);
    }

    UserEntity user = new UserEntity();
    user.setUsername(username);
    user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
    user.setRole(req.getRole() == null ? ROLE_USER : req.getRole());
    user.setStatus(req.getStatus() == null ? STATUS_ENABLED : req.getStatus());
    user.setPasswordVersion(0);
    try {
      userMapper.insert(user);
    } catch (DuplicateKeyException e) {
      // 并发下应用层查重会漏，由 uk_users_username 兜底
      throw BusinessException.badRequest("用户名已存在：" + username);
    }

    Date now = new Date();
    UserProfileEntity profile = new UserProfileEntity();
    profile.setUserId(user.getId());
    profile.setRealName(req.getRealName());
    profile.setPhone(req.getPhone());
    profile.setEmail(req.getEmail());
    profile.setIdCard(encryptOrNull(req.getIdCard()));
    profile.setBankCard(encryptOrNull(req.getBankCard()));
    profile.setBankName(req.getBankName());
    profile.setPosition(req.getPosition());
    profile.setSalary(req.getSalary());
    profile.setRecruitSource(req.getRecruitSource());
    profile.setEntryDate(req.getEntryDate());
    profile.setResumeMarkdown(req.getResumeMarkdown());
    profile.setResumeFileKey(req.getResumeFileKey());
    profile.setExt1(req.getExt1());
    profile.setExt2(req.getExt2());
    profile.setExt3(req.getExt3());
    profile.setCreatedAt(now);
    profile.setUpdatedAt(now);
    profile.setDeleted(NOT_DELETED);
    userProfileMapper.insert(profile);

    log.info("[用户管理] 新建用户 id={}, username={}, role={}", user.getId(), username, user.getRole());
    return user.getId();
  }

  /**
   * 更新用户：账号角色与员工资料。
   *
   * <p>状态变更请走 {@link #updateStatus(Long, String)}，此处不接受 status。
   *
   * @throws BusinessException 404 用户不存在
   */
  @Transactional
  public void updateUser(Long id, UserDtos.UpdateUserRequest req) {
    UserEntity user = getUserOrThrow(id);
    if (req.getRole() != null && !req.getRole().equals(user.getRole())) {
      user.setRole(req.getRole());
      userMapper.updateById(user);
    }

    UserProfileEntity profile = getProfileByUserId(id);
    boolean profileChanged = false;
    if (profile == null) {
      // 历史账号（早于本次改造）没有档案行，首次更新时补建
      profile = new UserProfileEntity();
      profile.setUserId(id);
      profile.setCreatedAt(new Date());
      profile.setDeleted(NOT_DELETED);
      profileChanged = true;
    }
    if (req.getRealName() != null) {
      profile.setRealName(req.getRealName());
      profileChanged = true;
    }
    if (req.getPhone() != null) {
      profile.setPhone(req.getPhone());
      profileChanged = true;
    }
    if (req.getEmail() != null) {
      profile.setEmail(req.getEmail());
      profileChanged = true;
    }
    if (req.getIdCard() != null) {
      profile.setIdCard(encryptOrNull(req.getIdCard()));
      profileChanged = true;
    }
    if (req.getBankCard() != null) {
      profile.setBankCard(encryptOrNull(req.getBankCard()));
      profileChanged = true;
    }
    if (req.getBankName() != null) {
      profile.setBankName(req.getBankName());
      profileChanged = true;
    }
    if (req.getPosition() != null) {
      profile.setPosition(req.getPosition());
      profileChanged = true;
    }
    if (req.getSalary() != null) {
      profile.setSalary(req.getSalary());
      profileChanged = true;
    }
    if (req.getRecruitSource() != null) {
      profile.setRecruitSource(req.getRecruitSource());
      profileChanged = true;
    }
    if (req.getEntryDate() != null) {
      profile.setEntryDate(req.getEntryDate());
      profileChanged = true;
    }
    if (req.getResumeMarkdown() != null) {
      profile.setResumeMarkdown(req.getResumeMarkdown());
      profileChanged = true;
    }
    if (req.getResumeFileKey() != null) {
      profile.setResumeFileKey(req.getResumeFileKey());
      profileChanged = true;
    }
    if (req.getExt1() != null) {
      profile.setExt1(req.getExt1());
      profileChanged = true;
    }
    if (req.getExt2() != null) {
      profile.setExt2(req.getExt2());
      profileChanged = true;
    }
    if (req.getExt3() != null) {
      profile.setExt3(req.getExt3());
      profileChanged = true;
    }

    if (profileChanged) {
      profile.setUpdatedAt(new Date());
      if (profile.getId() == null) {
        userProfileMapper.insert(profile);
      } else {
        userProfileMapper.updateById(profile);
      }
    }
    log.info("[用户管理] 更新用户 id={}, username={}", id, user.getUsername());
  }

  /**
   * 启用 / 禁用用户。
   *
   * <p>禁用后发布 {@link UserStatusChangedEvent}，由会话存储监听清除该用户全部登录会话 → 立即下线。
   *
   * @throws BusinessException 404 用户不存在；400 目标状态非法
   */
  @Transactional
  public void updateStatus(Long id, String status) {
    if (!STATUS_ENABLED.equals(status) && !STATUS_DISABLED.equals(status)) {
      throw BusinessException.badRequest("状态不合法，仅支持 enabled/disabled");
    }
    UserEntity user = getUserOrThrow(id);
    if (STATUS_DELETED.equals(user.getStatus())) {
      throw BusinessException.badRequest("用户已删除，无法变更状态");
    }
    if (status.equals(user.getStatus())) {
      log.info("[用户管理] 用户 {} 状态已是 {}，无需变更", user.getUsername(), status);
      return;
    }
    user.setStatus(status);
    userMapper.updateById(user);
    log.info("[用户管理] 用户状态变更 id={}, username={}, status={}", id, user.getUsername(), status);
    eventPublisher.publishEvent(new UserStatusChangedEvent(id, user.getUsername(), status));
  }

  /**
   * 重置用户密码（管理员操作），并令该用户所有会话失效。
   *
   * @throws BusinessException 404 用户不存在
   */
  @Transactional
  public void resetPassword(Long id, String newPassword) {
    UserEntity user = getUserOrThrow(id);
    // 改密后自增 passwordVersion：清理 Redis 会话失败时，数据库回退校验仍能拦住旧 token
    user.setPassword(passwordEncoder.encode(newPassword));
    int currentVersion = user.getPasswordVersion() == null ? 0 : user.getPasswordVersion();
    user.setPasswordVersion(currentVersion + 1);
    userMapper.updateById(user);
    log.info("[用户管理] 管理员重置密码 id={}, username={}", id, user.getUsername());
    eventPublisher.publishEvent(new PasswordChangedEvent(id, user.getUsername()));
  }

  /**
   * 逻辑删除用户：资料表置 deleted=1，账号置 status=deleted 并改名占位。
   *
   * <p>用户名改成 {@code 原名#deleted#<id>}，释放原用户名给新建账号，同时保留审计可追溯； 已删除用户无法登录。
   *
   * @throws BusinessException 404 用户不存在
   */
  @Transactional
  public void deleteUser(Long id) {
    UserEntity user = getUserOrThrow(id);
    if (STATUS_DELETED.equals(user.getStatus())) {
      log.info("[用户管理] 用户 {} 已删除，忽略重复删除", id);
      return;
    }
    UserProfileEntity profile = getProfileByUserId(id);
    if (profile != null) {
      profile.setDeleted(DELETED);
      profile.setUpdatedAt(new Date());
      userProfileMapper.updateById(profile);
    }
    String originalUsername = user.getUsername();
    user.setStatus(STATUS_DELETED);
    user.setUsername(originalUsername + "#deleted#" + id);
    userMapper.updateById(user);

    log.info("[用户管理] 逻辑删除用户 id={}, username={}", id, originalUsername);
    // 删除同样需要立即下线
    eventPublisher.publishEvent(new UserStatusChangedEvent(id, originalUsername, STATUS_DELETED));
  }

  /**
   * 用户详情。
   *
   * @throws BusinessException 404 用户不存在或已删除
   */
  public UserDtos.UserResponse getUserDetail(Long id) {
    UserEntity user = getUserOrThrow(id);
    return toResponse(user, getProfileByUserId(id));
  }

  /**
   * 现登录用户查看自己的信息（自助，无需 ADMIN）。
   *
   * <p>与后台详情同一套输出：身份证/银行卡仍为脱敏值，工资/职位等本人可见。
   *
   * @param userId 当前登录用户 ID（由 Controller 从 SecurityContext 取，不可信前端）
   * @throws BusinessException 404 用户不存在或已删除
   */
  public UserDtos.UserResponse getMyProfile(Long userId) {
    return getUserDetail(userId);
  }

  /**
   * 现登录用户修改自己的信息（自助，无需 ADMIN）。
   *
   * <p>只接受本人可维护的字段（联系方式、证件、简历、扩展字段）；角色、状态、工资、 职位、招聘来源、入职日期一律不可自改，故不入参类型。
   *
   * <p>只更新传入的字段，未传保持原值。
   *
   * @param userId 当前登录用户 ID（由 Controller 从 SecurityContext 取，不可信前端）
   * @throws BusinessException 404 用户不存在或已删除
   */
  @Transactional
  public void updateMyProfile(Long userId, UserDtos.UpdateSelfRequest req) {
    UserEntity user = getUserOrThrow(userId);

    UserProfileEntity profile = getProfileByUserId(userId);
    boolean profileChanged = false;
    if (profile == null) {
      // 历史账号没有档案行，首次自助编辑时补建
      profile = new UserProfileEntity();
      profile.setUserId(userId);
      profile.setCreatedAt(new Date());
      profile.setDeleted(NOT_DELETED);
      profileChanged = true;
    }
    if (req.getRealName() != null) {
      profile.setRealName(req.getRealName());
      profileChanged = true;
    }
    if (req.getPhone() != null) {
      profile.setPhone(req.getPhone());
      profileChanged = true;
    }
    if (req.getEmail() != null) {
      profile.setEmail(req.getEmail());
      profileChanged = true;
    }
    if (req.getIdCard() != null) {
      profile.setIdCard(encryptOrNull(req.getIdCard()));
      profileChanged = true;
    }
    if (req.getBankCard() != null) {
      profile.setBankCard(encryptOrNull(req.getBankCard()));
      profileChanged = true;
    }
    if (req.getBankName() != null) {
      profile.setBankName(req.getBankName());
      profileChanged = true;
    }
    if (req.getResumeMarkdown() != null) {
      profile.setResumeMarkdown(req.getResumeMarkdown());
      profileChanged = true;
    }
    if (req.getResumeFileKey() != null) {
      profile.setResumeFileKey(req.getResumeFileKey());
      profileChanged = true;
    }
    if (req.getExt1() != null) {
      profile.setExt1(req.getExt1());
      profileChanged = true;
    }
    if (req.getExt2() != null) {
      profile.setExt2(req.getExt2());
      profileChanged = true;
    }
    if (req.getExt3() != null) {
      profile.setExt3(req.getExt3());
      profileChanged = true;
    }

    if (!profileChanged) {
      log.info("[用户自助] 无字段变更，忽略: userId={}, username={}", userId, user.getUsername());
      return;
    }
    profile.setUpdatedAt(new Date());
    if (profile.getId() == null) {
      userProfileMapper.insert(profile);
    } else {
      userProfileMapper.updateById(profile);
    }
    log.info("[用户自助] 更新本人信息: userId={}, username={}", userId, user.getUsername());
  }

  /**
   * 用户分页列表。
   *
   * <p>默认过滤已删除账号；支持按用户名 / 姓名 / 手机号模糊、角色、状态、职位、招聘来源精确过滤。
   *
   * @param page 页码（从 1 开始，越界归一化）
   * @param pageSize 每页条数（上限 100）
   * @param username 用户名 / 姓名 / 手机号关键词（可空）
   * @param role 角色（可空）
   * @param status 状态（可空）
   * @param position 职位（可空）
   * @param recruitSource 招聘来源（可空）
   * @return 分页载荷
   */
  public PageResult<UserDtos.UserResponse> listUsers(
      int page,
      int pageSize,
      String username,
      String role,
      String status,
      String position,
      String recruitSource) {

    LambdaQueryWrapper<UserEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.ne(UserEntity::getStatus, STATUS_DELETED);
    if (username != null && !username.isBlank()) {
      String keyword = username.trim();
      // 姓名/手机号存在资料表，先取出命中的 userId 再与本表条件做 OR 组合
      List<Long> profileMatchedIds = findUserIdsByProfileKeyword(keyword);
      wrapper.and(
          w -> {
            w.like(UserEntity::getUsername, keyword);
            if (!profileMatchedIds.isEmpty()) {
              w.or().in(UserEntity::getId, profileMatchedIds);
            }
          });
    }
    if (role != null && !role.isBlank()) {
      wrapper.eq(UserEntity::getRole, role);
    }
    if (status != null && !status.isBlank()) {
      wrapper.eq(UserEntity::getStatus, status);
    }
    if (position != null && !position.isBlank()) {
      List<Long> ids = findUserIdsByProfileField(UserProfileEntity::getPosition, position.trim());
      if (ids.isEmpty()) {
        return emptyPage(page, pageSize);
      }
      wrapper.in(UserEntity::getId, ids);
    }
    if (recruitSource != null && !recruitSource.isBlank()) {
      List<Long> ids =
          findUserIdsByProfileField(UserProfileEntity::getRecruitSource, recruitSource.trim());
      if (ids.isEmpty()) {
        return emptyPage(page, pageSize);
      }
      wrapper.in(UserEntity::getId, ids);
    }
    wrapper.orderByDesc(UserEntity::getId);

    Page<UserEntity> pageResult =
        userMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);

    Map<Long, UserProfileEntity> profiles = loadProfiles(pageResult.getRecords());
    return PageQuery.toPageResult(pageResult, u -> toResponse(u, profiles.get(u.getId())));
  }

  // ============================================================
  //  内部方法
  // ============================================================

  private UserEntity getUserOrThrow(Long id) {
    UserEntity user = userMapper.selectById(id);
    if (user == null || STATUS_DELETED.equals(user.getStatus())) {
      throw BusinessException.notFound("用户不存在");
    }
    return user;
  }

  /** 取未删除的资料行；不存在返回 {@code null}。 */
  private UserProfileEntity getProfileByUserId(Long userId) {
    return userProfileMapper.selectOne(
        new LambdaQueryWrapper<UserProfileEntity>()
            .eq(UserProfileEntity::getUserId, userId)
            .eq(UserProfileEntity::getDeleted, NOT_DELETED));
  }

  /** 批量加载资料，避免列表逐条查询（N+1）。 */
  private Map<Long, UserProfileEntity> loadProfiles(List<UserEntity> users) {
    if (users == null || users.isEmpty()) {
      return Collections.emptyMap();
    }
    List<Long> ids = users.stream().map(UserEntity::getId).toList();
    List<UserProfileEntity> profiles =
        userProfileMapper.selectList(
            new LambdaQueryWrapper<UserProfileEntity>()
                .in(UserProfileEntity::getUserId, ids)
                .eq(UserProfileEntity::getDeleted, NOT_DELETED));
    Map<Long, UserProfileEntity> map = new LinkedHashMap<>();
    for (UserProfileEntity p : profiles) {
      map.put(p.getUserId(), p);
    }
    return map;
  }

  /** 按姓名或手机号模糊匹配出 userId 集合。 */
  private List<Long> findUserIdsByProfileKeyword(String keyword) {
    List<UserProfileEntity> list =
        userProfileMapper.selectList(
            new LambdaQueryWrapper<UserProfileEntity>()
                .select(UserProfileEntity::getUserId)
                .eq(UserProfileEntity::getDeleted, NOT_DELETED)
                .and(
                    w ->
                        w.like(UserProfileEntity::getRealName, keyword)
                            .or()
                            .like(UserProfileEntity::getPhone, keyword)));
    return list.stream().map(UserProfileEntity::getUserId).toList();
  }

  /** 按资料表的某个精确字段查出 userId 集合。 */
  private List<Long> findUserIdsByProfileField(
      com.baomidou.mybatisplus.core.toolkit.support.SFunction<UserProfileEntity, ?> column,
      String value) {
    List<UserProfileEntity> list =
        userProfileMapper.selectList(
            new LambdaQueryWrapper<UserProfileEntity>()
                .select(UserProfileEntity::getUserId)
                .eq(UserProfileEntity::getDeleted, NOT_DELETED)
                .eq(column, value));
    return list.stream().map(UserProfileEntity::getUserId).toList();
  }

  private static <T> PageResult<T> emptyPage(int page, int pageSize) {
    PageResult<T> empty = new PageResult<>();
    empty.setRecords(List.of());
    empty.setTotal(0L);
    empty.setCurrent(PageQuery.normalizePage(page));
    empty.setSize(PageQuery.normalizePageSize(pageSize));
    empty.setPages(0L);
    return empty;
  }

  private String encryptOrNull(String plain) {
    if (plain == null || plain.isBlank()) {
      return null;
    }
    return aesCipher.encrypt(plain);
  }

  /** 解密并按首尾各保留 4 位脱敏；密文异常时返回全掩码，避免整页报错。 */
  private String decryptAndMask(String cipherText) {
    if (cipherText == null || cipherText.isBlank()) {
      return null;
    }
    String plain;
    try {
      plain = aesCipher.decrypt(cipherText);
    } catch (RuntimeException e) {
      log.warn("[用户管理] 敏感字段解密失败，按全掩码返回: {}", e.getMessage());
      return "****";
    }
    int len = plain.length();
    if (len <= MASK_KEEP_HEAD + MASK_KEEP_TAIL) {
      return "*".repeat(len);
    }
    return plain.substring(0, MASK_KEEP_HEAD)
        + "*".repeat(len - MASK_KEEP_HEAD - MASK_KEEP_TAIL)
        + plain.substring(len - MASK_KEEP_TAIL);
  }

  private UserDtos.UserResponse toResponse(UserEntity user, UserProfileEntity profile) {
    UserDtos.UserResponse resp = new UserDtos.UserResponse();
    resp.setId(user.getId());
    resp.setUsername(user.getUsername());
    resp.setRole(user.getRole());
    resp.setStatus(user.getStatus());
    if (profile == null) {
      return resp;
    }
    resp.setRealName(profile.getRealName());
    resp.setPhone(profile.getPhone());
    resp.setEmail(profile.getEmail());
    resp.setIdCard(decryptAndMask(profile.getIdCard()));
    resp.setBankCard(decryptAndMask(profile.getBankCard()));
    resp.setBankName(profile.getBankName());
    resp.setPosition(profile.getPosition());
    resp.setSalary(profile.getSalary());
    resp.setRecruitSource(profile.getRecruitSource());
    resp.setEntryDate(profile.getEntryDate());
    resp.setResumeMarkdown(profile.getResumeMarkdown());
    resp.setResumeFileKey(profile.getResumeFileKey());
    resp.setExt1(profile.getExt1());
    resp.setExt2(profile.getExt2());
    resp.setExt3(profile.getExt3());
    resp.setCreatedAt(profile.getCreatedAt());
    resp.setUpdatedAt(profile.getUpdatedAt());
    return resp;
  }
}
