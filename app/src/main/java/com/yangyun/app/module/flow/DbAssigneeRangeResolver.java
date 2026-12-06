package com.yangyun.app.module.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.flowable.service.AssigneeRangeResolver;
import com.yangyun.llmai.rbac.entity.DepartmentMemberEntity;
import com.yangyun.llmai.rbac.entity.RbacRoleEntity;
import com.yangyun.llmai.rbac.entity.RbacUserRoleEntity;
import com.yangyun.llmai.rbac.mapper.DepartmentMemberMapper;
import com.yangyun.llmai.rbac.mapper.RbacRoleMapper;
import com.yangyun.llmai.rbac.mapper.RbacUserRoleMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 办理人范围解析实现：把部门/角色/用户范围展开成具体人员。
 *
 * <p>为什么放在 app 层：{@code llmai-flowable} 不依赖 rbac，只定义接口； 由 app 层用 rbac 的部门成员表、角色关联表实现。
 *
 * <p>优先档位：角色 &gt; 部门 &gt; 人。同一个人被多档命中时只保留最高档， 保证前端分组展示时不重复出现。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DbAssigneeRangeResolver implements AssigneeRangeResolver {

  private static final String SOURCE_ROLE = "ROLE";
  private static final String SOURCE_DEPARTMENT = "DEPARTMENT";
  private static final String SOURCE_USER = "USER";

  private final DepartmentMemberMapper departmentMemberMapper;
  private final RbacRoleMapper roleMapper;
  private final RbacUserRoleMapper userRoleMapper;

  @Override
  public RangeResult resolve(Set<Long> departmentIds, Set<String> roleCodes, Set<Long> userIds) {
    // 用 LinkedHashMap 去重并保留首次命中的档位，按角色->部门->人顺序插入即实现优先级
    Map<Long, RangeResult.Member> members = new LinkedHashMap<>();
    putRoleMembers(members, roleCodes);
    putDepartmentMembers(members, departmentIds);
    putDirectUsers(members, userIds);
    return new RangeResult(new ArrayList<>(members.values()));
  }

  /** 角色档：角色下全部用户。 */
  private void putRoleMembers(Map<Long, RangeResult.Member> members, Set<String> roleCodes) {
    if (roleCodes == null || roleCodes.isEmpty()) {
      return;
    }
    List<RbacRoleEntity> roles =
        roleMapper.selectList(
            new LambdaQueryWrapper<RbacRoleEntity>().in(RbacRoleEntity::getCode, roleCodes));
    if (roles.isEmpty()) {
      log.warn("办理人范围中的角色编码不存在: {}", roleCodes);
      return;
    }
    Map<Long, String> roleCodeById = new LinkedHashMap<>();
    for (RbacRoleEntity role : roles) {
      roleCodeById.put(role.getId(), role.getCode());
    }
    List<RbacUserRoleEntity> links =
        userRoleMapper.selectList(
            new LambdaQueryWrapper<RbacUserRoleEntity>()
                .in(RbacUserRoleEntity::getRoleId, roleCodeById.keySet()));
    for (RbacUserRoleEntity link : links) {
      members.putIfAbsent(
          link.getUserId(),
          new RangeResult.Member(
              link.getUserId(), SOURCE_ROLE, roleCodeById.get(link.getRoleId())));
    }
  }

  /** 部门档：部门下全部成员（本部门，不递归下级）。 */
  private void putDepartmentMembers(
      Map<Long, RangeResult.Member> members, Set<Long> departmentIds) {
    if (departmentIds == null || departmentIds.isEmpty()) {
      return;
    }
    List<DepartmentMemberEntity> rows =
        departmentMemberMapper.selectList(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .in(DepartmentMemberEntity::getDepartmentId, departmentIds));
    for (DepartmentMemberEntity row : rows) {
      members.putIfAbsent(
          row.getUserId(),
          new RangeResult.Member(
              row.getUserId(), SOURCE_DEPARTMENT, String.valueOf(row.getDepartmentId())));
    }
  }

  /** 用户档：直接指定的人。 */
  private void putDirectUsers(Map<Long, RangeResult.Member> members, Set<Long> userIds) {
    if (userIds == null || userIds.isEmpty()) {
      return;
    }
    for (Long userId : new LinkedHashSet<>(userIds)) {
      members.putIfAbsent(
          userId, new RangeResult.Member(userId, SOURCE_USER, String.valueOf(userId)));
    }
  }
}
