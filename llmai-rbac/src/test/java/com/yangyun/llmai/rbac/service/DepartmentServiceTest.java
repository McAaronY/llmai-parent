package com.yangyun.llmai.rbac.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rbac.dto.DepartmentDtos;
import com.yangyun.llmai.rbac.entity.DepartmentEntity;
import com.yangyun.llmai.rbac.entity.DepartmentMemberEntity;
import com.yangyun.llmai.rbac.mapper.DepartmentMapper;
import com.yangyun.llmai.rbac.mapper.DepartmentMemberMapper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 部门管理服务单元测试：建部门/编码唯一/删除保护/成员幂等/负责人校验/按人查部门。 */
@ExtendWith(MockitoExtension.class)
class DepartmentServiceTest {

  @Mock private DepartmentMapper departmentMapper;
  @Mock private DepartmentMemberMapper departmentMemberMapper;
  @Mock private UserMapper userMapper;

  @InjectMocks private DepartmentService departmentService;

  @BeforeAll
  static void initTableInfo() {
    // 容器外初始化 MyBatis-Plus TableInfo 缓存（LambdaQueryWrapper 解析列名需要）
    MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
    TableInfoHelper.initTableInfo(assistant, DepartmentEntity.class);
    TableInfoHelper.initTableInfo(assistant, DepartmentMemberEntity.class);
    TableInfoHelper.initTableInfo(assistant, UserEntity.class);
  }

  // ============================================================
  //  新增 / 修改
  // ============================================================

  @Test
  @DisplayName("新增顶级部门：level=1，path 含自身 ID")
  void createRootDepartment() {
    when(departmentMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    when(departmentMapper.insert(any(DepartmentEntity.class)))
        .thenAnswer(
            inv -> {
              DepartmentEntity e = inv.getArgument(0);
              e.setId(7L);
              return 1;
            });

    DepartmentDtos.CreateDepartmentRequest req = new DepartmentDtos.CreateDepartmentRequest();
    req.setCode("tech");
    req.setName("技术部");

    DepartmentDtos.DepartmentResponse resp = departmentService.create(req);

    ArgumentCaptor<DepartmentEntity> captor = ArgumentCaptor.forClass(DepartmentEntity.class);
    verify(departmentMapper, org.mockito.Mockito.atLeastOnce()).updateById(captor.capture());
    DepartmentEntity saved = captor.getValue();
    assertThat(saved.getPath()).isEqualTo("/7/");
    assertThat(saved.getLevel()).isEqualTo(1);
    assertThat(saved.getStatus()).isEqualTo("active");
    assertThat(saved.getDeleted()).isZero();
    assertThat(resp.getCode()).isEqualTo("tech");
  }

  @Test
  @DisplayName("新增部门：编码重复被拒绝")
  void createRejectsDuplicateCode() {
    DepartmentEntity existing = new DepartmentEntity();
    existing.setId(1L);
    existing.setCode("tech");
    when(departmentMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existing));

    DepartmentDtos.CreateDepartmentRequest req = new DepartmentDtos.CreateDepartmentRequest();
    req.setCode("tech");
    req.setName("技术部");

    assertThatThrownBy(() -> departmentService.create(req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("部门编码已存在");
    verify(departmentMapper, never()).insert(any(DepartmentEntity.class));
  }

  @Test
  @DisplayName("新增部门：负责人用户不存在被拒绝")
  void createRejectsMissingLeader() {
    when(departmentMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    when(userMapper.selectById(99L)).thenReturn(null);

    DepartmentDtos.CreateDepartmentRequest req = new DepartmentDtos.CreateDepartmentRequest();
    req.setCode("tech");
    req.setName("技术部");
    req.setLeaderId(99L);

    assertThatThrownBy(() -> departmentService.create(req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("负责人用户不存在");
  }

  @Test
  @DisplayName("调整上级：不能挂到自己的下级部门下")
  void updateRejectsCycle() {
    DepartmentEntity self = department(1L, null, "/1/", 1);
    DepartmentEntity child = department(2L, 1L, "/1/2/", 2);
    when(departmentMapper.selectById(1L)).thenReturn(self);
    when(departmentMapper.selectById(2L)).thenReturn(child);

    DepartmentDtos.UpdateDepartmentRequest req = new DepartmentDtos.UpdateDepartmentRequest();
    req.setParentId(2L);

    assertThatThrownBy(() -> departmentService.update(1L, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不能是自己的下级部门");
  }

  @Test
  @DisplayName("调整上级：不能挂到自己")
  void updateRejectsSelfParent() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));

    DepartmentDtos.UpdateDepartmentRequest req = new DepartmentDtos.UpdateDepartmentRequest();
    req.setParentId(1L);

    assertThatThrownBy(() -> departmentService.update(1L, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("上级部门不能是自己");
  }

  // ============================================================
  //  删除保护
  // ============================================================

  @Test
  @DisplayName("删除部门：存在下级部门时拒绝")
  void deleteRejectsWhenHasChildren() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(departmentMapper.selectCount(any(Wrapper.class))).thenReturn(2L);

    assertThatThrownBy(() -> departmentService.delete(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("存在下级部门");
    verify(departmentMapper, never()).deleteById(any(Long.class));
  }

  @Test
  @DisplayName("删除部门：存在成员时拒绝")
  void deleteRejectsWhenHasMembers() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(departmentMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
    when(departmentMemberMapper.selectCount(any(Wrapper.class))).thenReturn(3L);

    assertThatThrownBy(() -> departmentService.delete(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("名成员");
    verify(departmentMapper, never()).deleteById(any(Long.class));
  }

  @Test
  @DisplayName("删除部门：无下级无成员时逻辑删除")
  void deleteSucceedsWhenEmpty() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(departmentMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
    when(departmentMemberMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

    departmentService.delete(1L);

    verify(departmentMapper).deleteById(1L);
  }

  // ============================================================
  //  成员
  // ============================================================

  @Test
  @DisplayName("添加成员：已存在的成员不重复插入，但同步管理岗标记")
  void addMembersIsIdempotent() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(userMapper.selectList(any(Wrapper.class))).thenReturn(List.of(user(5L), user(6L)));
    DepartmentMemberEntity existed = new DepartmentMemberEntity();
    existed.setId(100L);
    existed.setDepartmentId(1L);
    existed.setUserId(5L);
    existed.setIsManager(0);
    when(departmentMemberMapper.selectList(any(Wrapper.class))).thenReturn(List.of(existed));
    when(departmentMemberMapper.selectOne(any(Wrapper.class))).thenReturn(existed);

    DepartmentDtos.AddMemberRequest req = new DepartmentDtos.AddMemberRequest();
    req.setUserIds(List.of(5L, 6L));
    req.setIsManager(1);

    departmentService.addMembers(1L, req);

    verify(departmentMemberMapper, org.mockito.Mockito.times(1))
        .insert(any(DepartmentMemberEntity.class));
    verify(departmentMemberMapper).updateById(existed);
    assertThat(existed.getIsManager()).isEqualTo(1);
  }

  @Test
  @DisplayName("添加成员：并发下先查后插仍撞唯一键时按幂等处理")
  void addMembersSwallowsDuplicateKey() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(userMapper.selectList(any(Wrapper.class))).thenReturn(List.of(user(5L)));
    // 先查未命中（模拟并发下另一请求已先插入）
    when(departmentMemberMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    when(departmentMemberMapper.insert(any(DepartmentMemberEntity.class)))
        .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_department_members"));

    DepartmentDtos.AddMemberRequest req = new DepartmentDtos.AddMemberRequest();
    req.setUserIds(List.of(5L));

    // 不应抛异常
    departmentService.addMembers(1L, req);

    verify(departmentMemberMapper).insert(any(DepartmentMemberEntity.class));
  }

  @Test
  @DisplayName("添加成员：用户不存在被拒绝")
  void addMembersRejectsMissingUser() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(userMapper.selectList(any(Wrapper.class))).thenReturn(List.of(user(5L)));

    DepartmentDtos.AddMemberRequest req = new DepartmentDtos.AddMemberRequest();
    req.setUserIds(List.of(5L, 9L));

    assertThatThrownBy(() -> departmentService.addMembers(1L, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("用户不存在");
    verify(departmentMemberMapper, never()).insert(any(DepartmentMemberEntity.class));
  }

  @Test
  @DisplayName("移除成员：不在部门中时报 404")
  void removeMemberRejectsWhenAbsent() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(departmentMemberMapper.delete(any(Wrapper.class))).thenReturn(0);

    assertThatThrownBy(() -> departmentService.removeMember(1L, 5L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("该用户不在部门中");
  }

  // ============================================================
  //  负责人
  // ============================================================

  @Test
  @DisplayName("设置负责人：非本部门成员被拒绝")
  void setLeaderRejectsNonMember() {
    when(departmentMapper.selectById(1L)).thenReturn(department(1L, null, "/1/", 1));
    when(userMapper.selectById(5L)).thenReturn(user(5L));
    when(departmentMemberMapper.selectCount(any(Wrapper.class))).thenReturn(0L);

    assertThatThrownBy(() -> departmentService.setLeader(1L, 5L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("负责人必须是该部门成员");
  }

  // ============================================================
  //  按人查部门（审批流程依赖）
  // ============================================================

  @Test
  @DisplayName("取部门主管：返回层级最浅且配置了负责人的部门负责人")
  void findLeaderOfUserReturnsTopLeader() {
    DepartmentMemberEntity membership = new DepartmentMemberEntity();
    membership.setDepartmentId(1L);
    membership.setUserId(5L);
    when(departmentMemberMapper.selectList(any(Wrapper.class))).thenReturn(List.of(membership));
    DepartmentEntity dept = department(1L, null, "/1/", 1);
    dept.setLeaderId(9L);
    when(departmentMapper.selectList(any(Wrapper.class))).thenReturn(List.of(dept));

    assertThat(departmentService.findLeaderOfUser(5L)).isEqualTo(9L);
  }

  @Test
  @DisplayName("取部门主管：无部门返回 null")
  void findLeaderOfUserReturnsNullWhenNoDepartment() {
    when(departmentMemberMapper.selectList(any(Wrapper.class))).thenReturn(List.of());

    assertThat(departmentService.findLeaderOfUser(5L)).isNull();
  }

  @Test
  @DisplayName("取部门主管：部门负责人就是自己时跳过")
  void findLeaderOfUserSkipsSelf() {
    DepartmentMemberEntity membership = new DepartmentMemberEntity();
    membership.setDepartmentId(1L);
    membership.setUserId(5L);
    when(departmentMemberMapper.selectList(any(Wrapper.class))).thenReturn(List.of(membership));
    DepartmentEntity dept = department(1L, null, "/1/", 1);
    dept.setLeaderId(5L);
    when(departmentMapper.selectList(any(Wrapper.class))).thenReturn(List.of(dept));

    assertThat(departmentService.findLeaderOfUser(5L)).isNull();
  }

  // ============================================================
  //  工具
  // ============================================================

  private DepartmentEntity department(Long id, Long parentId, String path, int level) {
    DepartmentEntity e = new DepartmentEntity();
    e.setId(id);
    e.setCode("dept-" + id);
    e.setName("部门" + id);
    e.setParentId(parentId);
    e.setPath(path);
    e.setLevel(level);
    e.setSortOrder(0);
    e.setStatus("active");
    e.setDeleted(0);
    return e;
  }

  private UserEntity user(Long id) {
    UserEntity u = new UserEntity();
    u.setId(id);
    u.setUsername("user" + id);
    return u;
  }
}
