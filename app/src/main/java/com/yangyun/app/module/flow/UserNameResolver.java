package com.yangyun.app.module.flow;

import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.flowable.service.ProcessUserNameResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 办理人姓名解析实现：按用户 ID 查 {@code users} 表取用户名。
 *
 * <p>为什么放在 app 层：{@code llmai-flowable} 不依赖用户体系，只定义接口 {@link ProcessUserNameResolver}； 由 app
 * 层注入实现，流程模块的进度接口即可返回姓名。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserNameResolver implements ProcessUserNameResolver {

  private final UserMapper userMapper;

  @Override
  public String resolveName(String userId) {
    if (userId == null || userId.isBlank()) {
      return null;
    }
    Long id;
    try {
      id = Long.parseLong(userId.trim());
    } catch (NumberFormatException e) {
      // 办理人可能是角色类占位符或外部标识，无法对应本地用户，不视为错误
      return null;
    }
    UserEntity user = userMapper.selectById(id);
    return user == null ? null : user.getUsername();
  }
}
