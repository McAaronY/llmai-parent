package com.yangyun.llmai.rbac.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rbac.dto.RbacDtos;
import com.yangyun.llmai.rbac.entity.RbacApiPermissionEntity;
import com.yangyun.llmai.rbac.entity.RbacRoleEntity;
import com.yangyun.llmai.rbac.entity.RbacRoleGroupEntity;
import com.yangyun.llmai.rbac.entity.RbacUserRoleEntity;
import com.yangyun.llmai.rbac.mapper.RbacApiPermissionMapper;
import com.yangyun.llmai.rbac.mapper.RbacRoleGroupMapper;
import com.yangyun.llmai.rbac.mapper.RbacRoleMapper;
import com.yangyun.llmai.rbac.mapper.RbacUserRoleMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 角色权限管理（RBAC）业务服务单元测试。 */
@ExtendWith(MockitoExtension.class)
class RbacServiceTest {

    @Mock
    private RbacRoleGroupMapper roleGroupMapper;
    @Mock
    private RbacRoleMapper roleMapper;
    @Mock
    private RbacUserRoleMapper userRoleMapper;
    @Mock
    private RbacApiPermissionMapper apiPermissionMapper;

    @InjectMocks
    private RbacService rbacService;

    // ============================================================
    //  角色分组
    // ============================================================

    @Test
    @DisplayName("新建角色分组：编码不重复时插入成功")
    void createRoleGroupSuccess() {
        when(roleGroupMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        ArgumentCaptor<RbacRoleGroupEntity> cap = ArgumentCaptor.forClass(RbacRoleGroupEntity.class);
        RbacDtos.CreateRoleGroupRequest req = new RbacDtos.CreateRoleGroupRequest();
        req.setCode("mes");
        req.setName("制造组");
        req.setSortOrder(2);

        rbacService.createRoleGroup(req);

        verify(roleGroupMapper).insert(cap.capture());
        assertThat(cap.getValue().getCode()).isEqualTo("mes");
        assertThat(cap.getValue().getSortOrder()).isEqualTo(2);
    }

    @Test
    @DisplayName("新建角色分组：编码重复时报 400")
    void createRoleGroupDuplicateCode() {
        when(roleGroupMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        RbacDtos.CreateRoleGroupRequest req = new RbacDtos.CreateRoleGroupRequest();
        req.setCode("mes");
        req.setName("制造组");
        assertThatThrownBy(() -> rbacService.createRoleGroup(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分组编码已存在");
        verify(roleGroupMapper, never()).insert(any(RbacRoleGroupEntity.class));
    }

    @Test
    @DisplayName("删除角色分组：组下有角色时禁止")
    void deleteRoleGroupWithRoles() {
        when(roleGroupMapper.selectById(1L)).thenReturn(roleGroup(1L));
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(2L);
        assertThatThrownBy(() -> rbacService.deleteRoleGroup(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仍有角色");
        verify(roleGroupMapper, never()).deleteById(any(RbacRoleGroupEntity.class));
    }

    @Test
    @DisplayName("删除角色分组：无角色时成功")
    void deleteRoleGroupEmpty() {
        when(roleGroupMapper.selectById(1L)).thenReturn(roleGroup(1L));
        when(roleMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        rbacService.deleteRoleGroup(1L);
        verify(roleGroupMapper).deleteById(anyLong());
    }

    // ============================================================
    //  角色
    // ============================================================

    @Test
    @DisplayName("删除内置角色：禁止")
    void deleteBuiltinRole() {
        RbacRoleEntity r = new RbacRoleEntity();
        r.setId(1L);
        r.setBuiltin(1);
        when(roleMapper.selectById(1L)).thenReturn(r);
        assertThatThrownBy(() -> rbacService.deleteRole(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("内置角色不可删除");
        verify(roleMapper, never()).deleteById(any(RbacRoleEntity.class));
    }

    @Test
    @DisplayName("删除已授权角色：禁止")
    void deleteAssignedRole() {
        RbacRoleEntity r = new RbacRoleEntity();
        r.setId(1L);
        r.setBuiltin(0);
        when(roleMapper.selectById(1L)).thenReturn(r);
        when(userRoleMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        assertThatThrownBy(() -> rbacService.deleteRole(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已授权给用户");
        verify(roleMapper, never()).deleteById(any(RbacRoleEntity.class));
    }

    @Test
    @DisplayName("删除自定义未授权角色：成功")
    void deleteCustomRole() {
        RbacRoleEntity r = new RbacRoleEntity();
        r.setId(1L);
        r.setBuiltin(0);
        when(roleMapper.selectById(1L)).thenReturn(r);
        when(userRoleMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        rbacService.deleteRole(1L);
        verify(roleMapper).deleteById(anyLong());
    }

    // ============================================================
    //  用户-角色授权
    // ============================================================

    @Test
    @DisplayName("给用户授权：覆盖式（先删后插）")
    void assignRolesOverwrite() {
        when(roleMapper.selectById(1L)).thenReturn(role(1L, 0));
        when(roleMapper.selectById(2L)).thenReturn(role(2L, 0));
        ArgumentCaptor<RbacUserRoleEntity> cap = ArgumentCaptor.forClass(RbacUserRoleEntity.class);
        rbacService.assignRoles(7L, List.of(1L, 2L));
        verify(userRoleMapper).delete(any(Wrapper.class));
        verify(userRoleMapper, org.mockito.Mockito.times(2)).insert(cap.capture());
        assertThat(cap.getAllValues()).allSatisfy(ur -> assertThat(ur.getUserId()).isEqualTo(7L));
    }

    @Test
    @DisplayName("给用户授权：空列表则只删除不插入")
    void assignRolesEmpty() {
        rbacService.assignRoles(7L, List.of());
        verify(userRoleMapper).delete(any(Wrapper.class));
        verify(userRoleMapper, never()).insert(any(RbacUserRoleEntity.class));
    }

    // ============================================================
    //  API 权限点匹配
    // ============================================================

    private static RbacApiPermissionEntity perm(Long id, String method, String path, String roles) {
        RbacApiPermissionEntity p = new RbacApiPermissionEntity();
        p.setId(id);
        p.setMethod(method);
        p.setPath(path);
        p.setAllowedRoles(roles);
        return p;
    }

    @Test
    @DisplayName("匹配权限点：方法精确匹配优先")
    void matchExactMethod() {
        RbacApiPermissionEntity p1 = perm(1L, "GET", "/api/mes/work-orders/**", "planner");
        RbacApiPermissionEntity p2 = perm(2L, "ALL", "/api/mes/work-orders/**", "admin");
        when(apiPermissionMapper.selectList(null)).thenReturn(List.of(p1, p2));
        RbacApiPermissionEntity hit = rbacService.findMatchingPermission("GET", "/api/mes/work-orders/123");
        assertThat(hit.getId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("匹配权限点：无精确方法时用 ALL 兜底")
    void matchAnyMethodFallback() {
        when(apiPermissionMapper.selectList(null))
                .thenReturn(List.of(perm(2L, "ALL", "/api/mes/**", "admin")));
        RbacApiPermissionEntity hit = rbacService.findMatchingPermission("POST", "/api/mes/plans");
        assertThat(hit.getId()).isEqualTo(2L);
    }

    @Test
    @DisplayName("匹配权限点：未命中返回 null")
    void matchNone() {
        when(apiPermissionMapper.selectList(null))
                .thenReturn(List.of(perm(1L, "GET", "/api/mes/work-orders/**", "planner")));
        assertThat(rbacService.findMatchingPermission("GET", "/api/blog/posts")).isNull();
    }

    // ============================================================
    //  权限判定 isAllowed
    // ============================================================

    @Test
    @DisplayName("权限判定：允许角色命中返回 true")
    void isAllowedHit() {
        assertThat(rbacService.isAllowed(perm(1L, "GET", "/x", "planner,viewer"),
                Set.of("planner", "user"))).isTrue();
    }

    @Test
    @DisplayName("权限判定：角色集合不含允许角色返回 false")
    void isAllowedMiss() {
        assertThat(rbacService.isAllowed(perm(1L, "GET", "/x", "planner"),
                Set.of("user"))).isFalse();
    }

    @Test
    @DisplayName("权限判定：allowed_roles 为空串放行")
    void isAllowedEmptyRoles() {
        assertThat(rbacService.isAllowed(perm(1L, "GET", "/x", ""),
                Set.of("user"))).isTrue();
    }

    @Test
    @DisplayName("权限判定：null 权限点放行")
    void isAllowedNullPerm() {
        assertThat(rbacService.isAllowed(null, Set.of("user"))).isTrue();
    }

    private static RbacRoleEntity role(Long id, Integer builtin) {
        RbacRoleEntity r = new RbacRoleEntity();
        r.setId(id);
        r.setBuiltin(builtin);
        return r;
    }

    private static RbacRoleGroupEntity roleGroup(Long id) {
        RbacRoleGroupEntity g = new RbacRoleGroupEntity();
        g.setId(id);
        g.setCode("g" + id);
        g.setName("分组" + id);
        return g;
    }
}