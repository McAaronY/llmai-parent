package com.yangyun.llmai.flowable.service;

import java.util.List;
import java.util.Set;

/**
 * 办理人范围解析扩展点：把「部门/角色/用户」范围解析成具体人员。
 *
 * <p>为什么是接口：{@code llmai-flowable} 不依赖用户体系（rbac / 部门模块）， 无法直接查角色成员、部门成员；由 app 层实现后注入。
 *
 * <p>优先档位：角色 &gt; 部门 &gt; 人。同一个人同时命中多档时，只按最高档返回一次。
 */
public interface AssigneeRangeResolver {

  /**
   * 解析人员范围。
   *
   * @param departmentIds 部门 ID 集合（可空）
   * @param roleCodes 角色编码集合（可空）
   * @param userIds 用户 ID 集合（可空）
   * @return 去重后的用户 ID，按「角色 &gt; 部门 &gt; 人」优先档位归并；都没命中返回空集合
   */
  RangeResult resolve(Set<Long> departmentIds, Set<String> roleCodes, Set<Long> userIds);

  /** 范围解析结果：最终人员 + 每人的来源档位。 */
  record RangeResult(List<Member> members) {

    public boolean isEmpty() {
      return members == null || members.isEmpty();
    }

    /** 成员及其命中来源。 */
    public record Member(Long userId, String source, String sourceKey) {}
  }
}
