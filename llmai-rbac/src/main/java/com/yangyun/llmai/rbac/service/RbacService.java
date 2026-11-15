package com.yangyun.llmai.rbac.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.AntPathMatcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 角色权限管理（RBAC）服务。
 *
 * <p>职责：角色分组、角色、用户-角色授权、API 权限点的 CRUD，以及请求鉴权所需的
 * 查询能力（用户角色集合 + 匹配权限点）。</p>
 *
 * <p>鉴权模型（方案 A）：权限点定义「HTTP 方法 + 路径模板 → 允许角色集合」，
 * 请求到达时由 {@code RbacPermissionFilter} 调用本服务的
 * {@link #findMatchingPermission(String, String)} 与 {@link #isAllowed(RbacApiPermissionEntity, Set)} 判定。</p>
 */
@Service
public class RbacService {

    /** 内置超管角色编码：拥有该角色可直接放行所有受保护接口。 */
    public static final String SUPER_ROLE = "admin";
    /** 最高业务角色编码：CEO 拥有全部业务接口权限（仍需 admin 访问管理接口）。 */
    public static final String CEO_ROLE = "ceo";
    /** 内置普通用户角色编码。 */
    public static final String DEFAULT_ROLE = "user";

    /**
     * 是否属于「超管放行」角色（admin 或 CEO）。
     * 拥有这些角色时跳过 API 权限点校验。
     */
    public static boolean isSuperRole(Set<String> userRoles) {
        return userRoles != null
                && (userRoles.contains(SUPER_ROLE) || userRoles.contains(CEO_ROLE));
    }

    private final RbacRoleGroupMapper roleGroupMapper;
    private final RbacRoleMapper roleMapper;
    private final RbacUserRoleMapper userRoleMapper;
    private final RbacApiPermissionMapper apiPermissionMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public RbacService(RbacRoleGroupMapper roleGroupMapper, RbacRoleMapper roleMapper,
            RbacUserRoleMapper userRoleMapper, RbacApiPermissionMapper apiPermissionMapper) {
        this.roleGroupMapper = roleGroupMapper;
        this.roleMapper = roleMapper;
        this.userRoleMapper = userRoleMapper;
        this.apiPermissionMapper = apiPermissionMapper;
    }

    // ============================================================
    //  角色分组
    // ============================================================

    /** 分组编码是否已存在。 */
    public boolean roleGroupCodeExists(String code) {
        Long c = roleGroupMapper.selectCount(
                new LambdaQueryWrapper<RbacRoleGroupEntity>().eq(RbacRoleGroupEntity::getCode, code));
        return c != null && c > 0;
    }

    /** 新建角色分组。 */
    public Long createRoleGroup(RbacDtos.CreateRoleGroupRequest req) {
        if (roleGroupCodeExists(req.getCode())) {
            throw new BusinessException(400, "分组编码已存在");
        }
        RbacRoleGroupEntity e = new RbacRoleGroupEntity();
        e.setCode(req.getCode());
        e.setName(req.getName());
        e.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
        e.setRemark(req.getRemark());
        roleGroupMapper.insert(e);
        return e.getId();
    }

    /** 更新角色分组。 */
    public void updateRoleGroup(Long id, RbacDtos.UpdateRoleGroupRequest req) {
        RbacRoleGroupEntity e = getRoleGroupOrThrow(id);
        if (req.getCode() != null && !req.getCode().equals(e.getCode())
                && roleGroupCodeExists(req.getCode())) {
            throw new BusinessException(400, "分组编码已存在");
        }
        if (req.getCode() != null) {
            e.setCode(req.getCode());
        }
        if (req.getName() != null) {
            e.setName(req.getName());
        }
        if (req.getSortOrder() != null) {
            e.setSortOrder(req.getSortOrder());
        }
        if (req.getRemark() != null) {
            e.setRemark(req.getRemark());
        }
        roleGroupMapper.updateById(e);
    }

    /** 删除角色分组（组下有角色时禁止删除）。 */
    @Transactional
    public void deleteRoleGroup(Long id) {
        getRoleGroupOrThrow(id);
        Long cnt = roleMapper.selectCount(
                new LambdaQueryWrapper<RbacRoleEntity>().eq(RbacRoleEntity::getGroupId, id));
        if (cnt != null && cnt > 0) {
            throw new BusinessException(400, "该分组下仍有角色，请先移除角色");
        }
        roleGroupMapper.deleteById(id);
    }

    /** 分组列表（含每组角色数）。 */
    public List<RbacDtos.RoleGroupResponse> listRoleGroups() {
        List<RbacRoleGroupEntity> groups = roleGroupMapper.selectList(new LambdaQueryWrapper<RbacRoleGroupEntity>()
                .orderByAsc(RbacRoleGroupEntity::getSortOrder, RbacRoleGroupEntity::getId));
        List<RbacDtos.RoleGroupResponse> result = new ArrayList<>();
        for (RbacRoleGroupEntity g : groups) {
            RbacDtos.RoleGroupResponse r = new RbacDtos.RoleGroupResponse();
            r.setId(g.getId());
            r.setCode(g.getCode());
            r.setName(g.getName());
            r.setSortOrder(g.getSortOrder());
            r.setRemark(g.getRemark());
            Long cnt = roleMapper.selectCount(
                    new LambdaQueryWrapper<RbacRoleEntity>().eq(RbacRoleEntity::getGroupId, g.getId()));
            r.setRoleCount(cnt == null ? 0 : cnt.intValue());
            result.add(r);
        }
        return result;
    }

    private RbacRoleGroupEntity getRoleGroupOrThrow(Long id) {
        RbacRoleGroupEntity e = roleGroupMapper.selectById(id);
        if (e == null) {
            throw new BusinessException(404, "角色分组不存在");
        }
        return e;
    }

    // ============================================================
    //  角色
    // ============================================================

    /** 角色编码是否已存在。 */
    public boolean roleCodeExists(String code) {
        Long c = roleMapper.selectCount(
                new LambdaQueryWrapper<RbacRoleEntity>().eq(RbacRoleEntity::getCode, code));
        return c != null && c > 0;
    }

    /** 新建角色。 */
    public Long createRole(RbacDtos.CreateRoleRequest req) {
        if (roleCodeExists(req.getCode())) {
            throw new BusinessException(400, "角色编码已存在");
        }
        if (req.getGroupId() != null) {
            roleGroupMapper.selectById(req.getGroupId());
            if (roleGroupMapper.selectById(req.getGroupId()) == null) {
                throw new BusinessException(400, "角色分组不存在");
            }
        }
        RbacRoleEntity e = new RbacRoleEntity();
        e.setCode(req.getCode());
        e.setName(req.getName());
        e.setGroupId(req.getGroupId());
        e.setBuiltin(0);
        e.setRemark(req.getRemark());
        roleMapper.insert(e);
        return e.getId();
    }

    /** 更新角色。 */
    public void updateRole(Long id, RbacDtos.UpdateRoleRequest req) {
        RbacRoleEntity e = getRoleOrThrow(id);
        if (req.getName() != null) {
            e.setName(req.getName());
        }
        if (req.getGroupId() != null) {
            if (roleGroupMapper.selectById(req.getGroupId()) == null) {
                throw new BusinessException(400, "角色分组不存在");
            }
            e.setGroupId(req.getGroupId());
        }
        if (req.getRemark() != null) {
            e.setRemark(req.getRemark());
        }
        roleMapper.updateById(e);
    }

    /** 删除角色（内置角色禁止删除；被用户授权引用时禁止删除）。 */
    @Transactional
    public void deleteRole(Long id) {
        RbacRoleEntity e = getRoleOrThrow(id);
        if (e.getBuiltin() != null && e.getBuiltin() == 1) {
            throw new BusinessException(400, "内置角色不可删除");
        }
        Long cnt = userRoleMapper.selectCount(
                new LambdaQueryWrapper<RbacUserRoleEntity>().eq(RbacUserRoleEntity::getRoleId, id));
        if (cnt != null && cnt > 0) {
            throw new BusinessException(400, "该角色已授权给用户，请先解除授权");
        }
        roleMapper.deleteById(id);
    }

    /** 角色列表。 */
    public List<RbacDtos.RoleResponse> listRoles(Long groupId) {
        LambdaQueryWrapper<RbacRoleEntity> qw = new LambdaQueryWrapper<RbacRoleEntity>()
                .orderByAsc(RbacRoleEntity::getGroupId, RbacRoleEntity::getId);
        if (groupId != null) {
            qw.eq(RbacRoleEntity::getGroupId, groupId);
        }
        return roleMapper.selectList(qw).stream().map(this::toRoleResponse).collect(Collectors.toList());
    }

    private RbacDtos.RoleResponse toRoleResponse(RbacRoleEntity e) {
        RbacDtos.RoleResponse r = new RbacDtos.RoleResponse();
        r.setId(e.getId());
        r.setCode(e.getCode());
        r.setName(e.getName());
        r.setGroupId(e.getGroupId());
        r.setBuiltin(e.getBuiltin());
        r.setRemark(e.getRemark());
        r.setCreatedAt(e.getCreatedAt());
        r.setUpdatedAt(e.getUpdatedAt());
        return r;
    }

    private RbacRoleEntity getRoleOrThrow(Long id) {
        RbacRoleEntity e = roleMapper.selectById(id);
        if (e == null) {
            throw new BusinessException(404, "角色不存在");
        }
        return e;
    }

    // ============================================================
    //  用户-角色授权
    // ============================================================

    /** 给用户批量绑定角色（覆盖式：先删后插）。 */
    @Transactional
    public void assignRoles(Long userId, List<Long> roleIds) {
        userRoleMapper.delete(new LambdaQueryWrapper<RbacUserRoleEntity>()
                .eq(RbacUserRoleEntity::getUserId, userId));
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        for (Long roleId : new HashSet<>(roleIds)) {
            getRoleOrThrow(roleId);
            RbacUserRoleEntity ur = new RbacUserRoleEntity();
            ur.setUserId(userId);
            ur.setRoleId(roleId);
            userRoleMapper.insert(ur);
        }
    }

    /** 查询用户绑定的角色。 */
    public List<RbacDtos.RoleResponse> listUserRoles(Long userId) {
        List<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<RbacUserRoleEntity>()
                .eq(RbacUserRoleEntity::getUserId, userId)).stream()
                .map(RbacUserRoleEntity::getRoleId).collect(Collectors.toList());
        if (roleIds.isEmpty()) {
            return Collections.emptyList();
        }
        return roleMapper.selectBatchIds(roleIds).stream()
                .map(this::toRoleResponse).collect(Collectors.toList());
    }

    /** 查询用户的全部角色编码（含内置默认 user 角色兜底）。供 JWT 签发与鉴权使用。 */
    public Set<String> listUserRoleCodes(Long userId) {
        Set<String> codes = new HashSet<>(roleMapper.selectRoleCodesByUserId(userId));
        return codes;
    }

    // ============================================================
    //  API 权限点
    // ============================================================

    /** 新建 API 权限点。 */
    public Long createApiPermission(RbacDtos.CreateApiPermissionRequest req) {
        RbacApiPermissionEntity e = new RbacApiPermissionEntity();
        e.setMethod(normalizeMethod(req.getMethod()));
        e.setPath(req.getPath());
        e.setAllowedRoles(req.getAllowedRoles() == null ? "" : req.getAllowedRoles().trim());
        e.setDescription(req.getDescription());
        apiPermissionMapper.insert(e);
        return e.getId();
    }

    /** 更新 API 权限点。 */
    public void updateApiPermission(Long id, RbacDtos.UpdateApiPermissionRequest req) {
        RbacApiPermissionEntity e = getApiPermissionOrThrow(id);
        if (req.getMethod() != null) {
            e.setMethod(normalizeMethod(req.getMethod()));
        }
        if (req.getPath() != null) {
            e.setPath(req.getPath());
        }
        if (req.getAllowedRoles() != null) {
            e.setAllowedRoles(req.getAllowedRoles().trim());
        }
        if (req.getDescription() != null) {
            e.setDescription(req.getDescription());
        }
        apiPermissionMapper.updateById(e);
    }

    /** 删除 API 权限点。 */
    public void deleteApiPermission(Long id) {
        getApiPermissionOrThrow(id);
        apiPermissionMapper.deleteById(id);
    }

    /** 权限点列表。 */
    public List<RbacDtos.ApiPermissionResponse> listApiPermissions(String method, String path) {
        LambdaQueryWrapper<RbacApiPermissionEntity> qw = new LambdaQueryWrapper<RbacApiPermissionEntity>()
                .orderByAsc(RbacApiPermissionEntity::getPath, RbacApiPermissionEntity::getMethod);
        if (method != null && !method.isBlank()) {
            qw.eq(RbacApiPermissionEntity::getMethod, normalizeMethod(method));
        }
        if (path != null && !path.isBlank()) {
            qw.like(RbacApiPermissionEntity::getPath, path);
        }
        return apiPermissionMapper.selectList(qw).stream().map(e -> {
            RbacDtos.ApiPermissionResponse r = new RbacDtos.ApiPermissionResponse();
            r.setId(e.getId());
            r.setMethod(e.getMethod());
            r.setPath(e.getPath());
            r.setAllowedRoles(e.getAllowedRoles());
            r.setDescription(e.getDescription());
            r.setCreatedAt(e.getCreatedAt());
            r.setUpdatedAt(e.getUpdatedAt());
            return r;
        }).collect(Collectors.toList());
    }

    private RbacApiPermissionEntity getApiPermissionOrThrow(Long id) {
        RbacApiPermissionEntity e = apiPermissionMapper.selectById(id);
        if (e == null) {
            throw new BusinessException(404, "API 权限点不存在");
        }
        return e;
    }

    private String normalizeMethod(String method) {
        return method == null || method.isBlank() ? "ALL" : method.trim().toUpperCase();
    }

    // ============================================================
    //  鉴权判定（供 RbacPermissionFilter 调用）
    // ============================================================

    /**
     * 匹配请求对应的权限点：遍历全部权限点，找「方法匹配 且 路径模板匹配」的那条。
     * 规则：先按「方法精确匹配」优先；若找不到再按「ALL」方法兜底。
     *
     * @return 命中的权限点；未命中返回 {@code null}（表示无权限约束，放行）
     */
    public RbacApiPermissionEntity findMatchingPermission(String method, String uri) {
        List<RbacApiPermissionEntity> all = apiPermissionMapper.selectList(null);
        String upperMethod = method == null ? "ALL" : method.trim().toUpperCase();
        RbacApiPermissionEntity best = null;
        for (RbacApiPermissionEntity p : all) {
            boolean pathMatch = pathMatcher.match(p.getPath(), uri);
            if (!pathMatch) {
                continue;
            }
            // 方法不匹配且非 ALL 则跳过
            boolean methodMatch = "ALL".equals(p.getMethod())
                    || p.getMethod() == null || p.getMethod().isBlank()
                    || p.getMethod().equalsIgnoreCase(upperMethod);
            if (!methodMatch) {
                continue;
            }
            // 选择「最具体」权限点：路径模板越长越具体；同样长度方法精确匹配优先
            if (best == null || moreSpecificThan(p, best, upperMethod)) {
                best = p;
            }
        }
        return best;
    }

    /** 判断 p 是否比 best 更具体（优先更长 path，其次方法精确匹配）。 */
    private boolean moreSpecificThan(RbacApiPermissionEntity p, RbacApiPermissionEntity best,
            String upperMethod) {
        int lp = p.getPath() == null ? 0 : p.getPath().length();
        int lb = best.getPath() == null ? 0 : best.getPath().length();
        if (lp != lb) {
            return lp > lb;
        }
        // 同 path 长度：精确方法优先于 ALL
        boolean pExact = p.getMethod() != null && p.getMethod().equalsIgnoreCase(upperMethod);
        boolean bExact = best.getMethod() != null && best.getMethod().equalsIgnoreCase(upperMethod);
        return pExact && !bExact;
    }

    /**
     * 校验用户是否被允许访问某权限点。
     *
     * @param perm 命中权限点
     * @param userRoles 用户拥有的角色编码集合（大小写敏感）
     * @return true=允许；false=禁止
     */
    public boolean isAllowed(RbacApiPermissionEntity perm, Set<String> userRoles) {
        if (perm == null) {
            return true;
        }
        if (perm.getAllowedRoles() == null || perm.getAllowedRoles().isBlank()) {
            // 空串 = 任意登录用户可访问
            return true;
        }
        if (userRoles == null || userRoles.isEmpty()) {
            return false;
        }
        Set<String> allowed = new HashSet<>(
                Arrays.stream(perm.getAllowedRoles().split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toList()));
        for (String role : userRoles) {
            if (allowed.contains(role)) {
                return true;
            }
        }
        return false;
    }
}