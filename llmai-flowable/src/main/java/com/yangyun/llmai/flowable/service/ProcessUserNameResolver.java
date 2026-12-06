package com.yangyun.llmai.flowable.service;

/**
 * 办理人姓名解析扩展点。
 *
 * <p>为什么是接口：{@code llmai-flowable} 不依赖用户体系模块（rbac），无法直接查用户姓名； 由 app
 * 层提供一个实现（{@code @Component}），流程模块按需调用。
 *
 * <p>未提供实现时，进度接口只返回用户 ID，`assigneeName` 为 null——功能不缺失，只是少一列展示。
 */
public interface ProcessUserNameResolver {

  /**
   * 按用户 ID 取姓名。
   *
   * @param userId 用户 ID（流程里的办理人是字符串形式）
   * @return 姓名；查不到返回 null
   */
  String resolveName(String userId);
}
