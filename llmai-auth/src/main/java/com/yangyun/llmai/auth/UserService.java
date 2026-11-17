package com.yangyun.llmai.auth;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 用户服务（对应 Go routes.go 的 Login/Register 逻辑）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;

    /** 登录校验，成功返回用户（role 为空补 'user'）。 */
    public UserEntity login(String username, String password) {
        UserEntity user;
        try {
            user = userMapper.selectOne(
                    new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        } catch (DataAccessException e) {
            log.error("login query error", e);
            throw new BusinessException(500, "Failed to login");
        }
        if (user == null || !passwordEncoder.matches(password, user.getPassword())) {
            throw new BusinessException(400, "Invalid username or password");
        }
        if (user.getRole() == null || user.getRole().isBlank()) {
            user.setRole("user");
        }
        return user;
    }

    /** 注册：查重 → bcrypt 哈希 → 插入（role 使用表默认 'user'）。 */
    public void register(String username, String password) {
        Long exists = userMapper.selectCount(
                new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        if (exists != null && exists > 0) {
            throw new BusinessException(400, "用户名已存在");
        }
        try {
            UserEntity u = new UserEntity();
            u.setUsername(username);
            u.setPassword(passwordEncoder.encode(password));
            u.setRole("user");
            userMapper.insert(u);
        } catch (DataAccessException e) {
            log.error("register insert error", e);
            throw new BusinessException(500, "Failed to register user");
        }
    }

    /** 用户是否存在（JWT 中间件回查数据库用）。 */
    public boolean exists(String username) {
        Long c = userMapper.selectCount(
                new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        return c != null && c > 0;
    }

    /**
     * 按用户名读取完整用户实体（供 {@code GET /auth/me} 使用）。
     *
     * @return 实体，未找到返回 {@code null}
     * @throws BusinessException 500 数据库异常
     */
    public UserEntity findByUsername(String username) {
        try {
            return userMapper.selectOne(
                    new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        } catch (DataAccessException e) {
            log.error("findByUsername error, username={}", username, e);
            throw new BusinessException(500, "Failed to load user");
        }
    }

    /**
     * 修改密码（需登录后调用）。
     * <p>
     * 校验旧密码正确后，bcrypt 哈希新密码并自增 {@code passwordVersion}， 使所有使用旧 version 签发的 JWT 失效。
     * </p>
     *
     * @param username 当前登录用户名（由 controller 从 SecurityContext 传入，不可信前端）
     * @param oldPassword 旧密码明文
     * @param newPassword 新密码明文（长度校验已在 controller 完成）
     * @return 更新后的 {@link UserEntity}（含新 passwordVersion）
     * @throws BusinessException 400 用户不存在 / 原密码错误；500 数据库异常
     */
    public UserEntity changePassword(String username, String oldPassword, String newPassword) {
        UserEntity user;
        try {
            user = userMapper.selectOne(
                    new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, username));
        } catch (DataAccessException e) {
            log.error("changePassword query error", e);
            throw new BusinessException(500, "Failed to change password");
        }
        if (user == null) {
            throw new BusinessException(400, "用户不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BusinessException(400, "原密码错误");
        }
        try {
            user.setPassword(passwordEncoder.encode(newPassword));
            // null 场景是 schema 刚补列后老用户还没读到值，统一当作 0 起步
            int currentVersion = user.getPasswordVersion() == null ? 0 : user.getPasswordVersion();
            user.setPasswordVersion(currentVersion + 1);
            userMapper.updateById(user);
            log.info("用户 {} 密码已修改，passwordVersion 自增为 {}", username, user.getPasswordVersion());
            // 通知会话存储清除该用户全部登录会话，使旧 JWT 立即失效
            eventPublisher.publishEvent(new PasswordChangedEvent(user.getId(), username));
            return user;
        } catch (DataAccessException e) {
            log.error("changePassword update error", e);
            throw new BusinessException(500, "Failed to change password");
        }
    }
}
