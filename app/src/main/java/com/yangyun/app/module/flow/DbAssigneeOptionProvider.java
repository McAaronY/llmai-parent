package com.yangyun.app.module.flow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.AccountStatus;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.service.AssigneeOptionProvider;
import com.yangyun.llmai.rbac.dto.DepartmentDtos;
import com.yangyun.llmai.rbac.dto.RbacDtos;
import com.yangyun.llmai.rbac.service.DepartmentService;
import com.yangyun.llmai.rbac.service.RbacService;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 办理人选项实现：一次性返回部门、角色、用户三类选项，供流程设计器多选下拉使用。
 *
 * <p>为什么要合并：前端配审批人时需要在一个下拉里跨类型多选，分散请求三个接口再拼 会让每个端各写一套合并逻辑，且类型标识容易不一致；这里统一给出 value/label 结构。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DbAssigneeOptionProvider implements AssigneeOptionProvider {

  /** 用户选项最多返回条数：避免一次性把全量用户灌给前端。 */
  private static final int MAX_USER_OPTIONS = 500;

  private final DepartmentService departmentService;
  private final RbacService rbacService;
  private final UserMapper userMapper;

  @Override
  public FlowableDtos.AssigneeOptionsResponse options() {
    FlowableDtos.AssigneeOptionsResponse resp = new FlowableDtos.AssigneeOptionsResponse();
    resp.setDepartments(departments());
    resp.setRoles(roles());
    resp.setUsers(users());
    return resp;
  }

  /** 部门选项：只取正常状态的部门。 */
  private List<FlowableDtos.OptionItem> departments() {
    List<DepartmentDtos.DepartmentResponse> departments = departmentService.departmentsForOption();
    List<FlowableDtos.OptionItem> items = new ArrayList<>();
    for (DepartmentDtos.DepartmentResponse dept : departments) {
      items.add(option(String.valueOf(dept.getId()), dept.getName()));
    }
    return items;
  }

  /** 角色选项。 */
  private List<FlowableDtos.OptionItem> roles() {
    List<RbacDtos.RoleResponse> roles = rbacService.listRoles(null);
    List<FlowableDtos.OptionItem> items = new ArrayList<>();
    for (RbacDtos.RoleResponse role : roles) {
      items.add(option(role.getCode(), role.getName()));
    }
    return items;
  }

  /** 用户选项：按 ID 升序取前 {@value #MAX_USER_OPTIONS} 个启用用户。 */
  private List<FlowableDtos.OptionItem> users() {
    List<UserEntity> users =
        userMapper.selectList(
            new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getStatus, AccountStatus.ENABLED)
                .orderByAsc(UserEntity::getId)
                .last("LIMIT " + MAX_USER_OPTIONS));
    List<FlowableDtos.OptionItem> items = new ArrayList<>();
    for (UserEntity user : users) {
      items.add(option(String.valueOf(user.getId()), user.getUsername()));
    }
    return items;
  }

  /** 构造一个选项。 */
  private FlowableDtos.OptionItem option(String value, String label) {
    FlowableDtos.OptionItem item = new FlowableDtos.OptionItem();
    item.setValue(value);
    item.setLabel(label);
    return item;
  }
}
