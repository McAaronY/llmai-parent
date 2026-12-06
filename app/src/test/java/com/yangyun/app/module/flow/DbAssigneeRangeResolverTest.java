package com.yangyun.app.module.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yangyun.llmai.flowable.service.AssigneeRangeResolver;
import com.yangyun.llmai.rbac.entity.DepartmentMemberEntity;
import com.yangyun.llmai.rbac.entity.RbacRoleEntity;
import com.yangyun.llmai.rbac.entity.RbacUserRoleEntity;
import com.yangyun.llmai.rbac.mapper.DepartmentMemberMapper;
import com.yangyun.llmai.rbac.mapper.RbacRoleMapper;
import com.yangyun.llmai.rbac.mapper.RbacUserRoleMapper;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@link DbAssigneeRangeResolver} 单元测试：三档范围展开与「角色 &gt; 部门 &gt; 人」优先级。 */
@ExtendWith(MockitoExtension.class)
class DbAssigneeRangeResolverTest {

  @Mock private DepartmentMemberMapper departmentMemberMapper;
  @Mock private RbacRoleMapper roleMapper;
  @Mock private RbacUserRoleMapper userRoleMapper;

  private DbAssigneeRangeResolver resolver;

  @BeforeAll
  static void initTableInfo() {
    // 容器外初始化 MyBatis-Plus TableInfo 缓存（LambdaQueryWrapper 解析列名需要）
    MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
    TableInfoHelper.initTableInfo(assistant, DepartmentMemberEntity.class);
    TableInfoHelper.initTableInfo(assistant, RbacRoleEntity.class);
    TableInfoHelper.initTableInfo(assistant, RbacUserRoleEntity.class);
  }

  @BeforeEach
  void setUp() {
    resolver = new DbAssigneeRangeResolver(departmentMemberMapper, roleMapper, userRoleMapper);
  }

  private RbacRoleEntity role(Long id, String code) {
    RbacRoleEntity e = new RbacRoleEntity();
    e.setId(id);
    e.setCode(code);
    return e;
  }

  private RbacUserRoleEntity link(Long userId, Long roleId) {
    RbacUserRoleEntity e = new RbacUserRoleEntity();
    e.setUserId(userId);
    e.setRoleId(roleId);
    return e;
  }

  private DepartmentMemberEntity member(Long departmentId, Long userId) {
    DepartmentMemberEntity e = new DepartmentMemberEntity();
    e.setDepartmentId(departmentId);
    e.setUserId(userId);
    return e;
  }

  @Test
  @DisplayName("只有部门范围：展开部门全部成员，来源为 DEPARTMENT")
  void resolvesDepartmentMembers() {
    when(departmentMemberMapper.selectList(any()))
        .thenReturn(List.of(member(5L, 2L), member(5L, 3L)));

    AssigneeRangeResolver.RangeResult result = resolver.resolve(Set.of(5L), Set.of(), Set.of());

    assertThat(result.members())
        .extracting(AssigneeRangeResolver.RangeResult.Member::userId)
        .containsExactly(2L, 3L);
    assertThat(result.members())
        .allMatch(m -> "DEPARTMENT".equals(m.source()) && "5".equals(m.sourceKey()));
  }

  @Test
  @DisplayName("只有角色范围：展开角色全部成员，来源为 ROLE")
  void resolvesRoleMembers() {
    when(roleMapper.selectList(any())).thenReturn(List.of(role(12L, "ceo")));
    when(userRoleMapper.selectList(any())).thenReturn(List.of(link(12L, 12L)));

    AssigneeRangeResolver.RangeResult result = resolver.resolve(Set.of(), Set.of("ceo"), Set.of());

    assertThat(result.members()).hasSize(1);
    assertThat(result.members().get(0).source()).isEqualTo("ROLE");
    assertThat(result.members().get(0).sourceKey()).isEqualTo("ceo");
  }

  @Test
  @DisplayName("同一人命中角色与部门时只保留角色档")
  void roleWinsOverDepartment() {
    when(roleMapper.selectList(any())).thenReturn(List.of(role(12L, "ceo")));
    when(userRoleMapper.selectList(any())).thenReturn(List.of(link(2L, 12L)));
    when(departmentMemberMapper.selectList(any()))
        .thenReturn(List.of(member(5L, 2L), member(5L, 3L)));

    AssigneeRangeResolver.RangeResult result =
        resolver.resolve(Set.of(5L), Set.of("ceo"), Set.of());

    assertThat(result.members()).hasSize(2);
    assertThat(result.members().get(0).userId()).isEqualTo(2L);
    assertThat(result.members().get(0).source()).isEqualTo("ROLE");
    assertThat(result.members().get(1).userId()).isEqualTo(3L);
    assertThat(result.members().get(1).source()).isEqualTo("DEPARTMENT");
  }

  @Test
  @DisplayName("同一人命中部门与直接指定时只保留部门档")
  void departmentWinsOverUser() {
    when(departmentMemberMapper.selectList(any())).thenReturn(List.of(member(5L, 3L)));

    AssigneeRangeResolver.RangeResult result = resolver.resolve(Set.of(5L), Set.of(), Set.of(3L));

    assertThat(result.members()).hasSize(1);
    assertThat(result.members().get(0).source()).isEqualTo("DEPARTMENT");
  }

  @Test
  @DisplayName("范围全空返回空结果")
  void emptyRangeReturnsEmpty() {
    AssigneeRangeResolver.RangeResult result = resolver.resolve(Set.of(), Set.of(), Set.of());

    assertThat(result.isEmpty()).isTrue();
  }

  @Test
  @DisplayName("角色编码不存在时忽略，不抛错")
  void unknownRoleIgnored() {
    when(roleMapper.selectList(any())).thenReturn(List.of());

    AssigneeRangeResolver.RangeResult result =
        resolver.resolve(Set.of(), Set.of("not_exists"), Set.of());

    assertThat(result.isEmpty()).isTrue();
  }
}
