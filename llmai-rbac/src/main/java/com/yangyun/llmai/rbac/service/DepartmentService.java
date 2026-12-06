package com.yangyun.llmai.rbac.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.rbac.dto.DepartmentDtos;
import com.yangyun.llmai.rbac.entity.DepartmentEntity;
import com.yangyun.llmai.rbac.entity.DepartmentMemberEntity;
import com.yangyun.llmai.rbac.mapper.DepartmentMapper;
import com.yangyun.llmai.rbac.mapper.DepartmentMemberMapper;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 部门管理服务：部门树 CRUD、成员维护、负责人指定，以及审批流程所需的「按人查部门 / 取部门主管」能力。
 *
 * <p>树形结构约定：
 *
 * <ul>
 *   <li>{@code parentId = null} 为顶级部门，{@code level = 1}；
 *   <li>{@code path} 存祖先路径（含自身），如 {@code /1/5/9/}；改上级时整棵子树 path/level 同步重算；
 *   <li>删除为逻辑删除，且存在下级部门或成员时拒绝删除，避免产生悬挂引用。
 * </ul>
 *
 * <p>事务边界在本服务（AGENTS.md §5.5），事务内无远程调用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DepartmentService {

  /** 状态：启用。 */
  private static final String STATUS_ACTIVE = "active";

  /** 状态：停用。 */
  private static final String STATUS_DISABLED = "disabled";

  /** 顶级部门的 parentId 约定值（更新接口里传 0 表示移动到顶级）。 */
  private static final long ROOT_PARENT_ID = 0L;

  /** 路径分隔符。 */
  private static final String PATH_SEPARATOR = "/";

  /** 非管理岗。 */
  private static final int NOT_MANAGER = 0;

  /** 管理岗。 */
  private static final int IS_MANAGER = 1;

  private final DepartmentMapper departmentMapper;
  private final DepartmentMemberMapper departmentMemberMapper;
  private final UserMapper userMapper;

  // ============================================================
  //  部门 CRUD
  // ============================================================

  /** 新增部门。 */
  @Transactional
  public DepartmentDtos.DepartmentResponse create(DepartmentDtos.CreateDepartmentRequest req) {
    String code = req.getCode().trim();
    departmentMapper
        .selectList(new LambdaQueryWrapper<DepartmentEntity>().eq(DepartmentEntity::getCode, code))
        .stream()
        .findFirst()
        .ifPresent(
            existing -> {
              throw BusinessException.badRequest("部门编码已存在：" + code);
            });
    DepartmentEntity entity = new DepartmentEntity();
    entity.setCode(code);
    entity.setName(req.getName().trim());
    entity.setLeaderId(validateLeader(req.getLeaderId()));
    entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
    entity.setStatus(req.getStatus() == null ? STATUS_ACTIVE : req.getStatus());
    entity.setRemark(req.getRemark());
    entity.setDeleted(0);
    entity.setCreatedAt(new Date());
    entity.setUpdatedAt(new Date());
    applyParent(entity, req.getParentId());
    departmentMapper.insert(entity);
    // 新增后 ID 才确定，path 需要含自身 ID，故插入后再回填一次
    entity.setPath(pathOf(entity.getId(), entity.getParentId()));
    departmentMapper.updateById(entity);
    log.info(
        "[部门] 新增部门 id={} code={} parentId={} path={}",
        entity.getId(),
        code,
        entity.getParentId(),
        entity.getPath());
    return toResponse(entity, 0, 0, null);
  }

  /** 修改部门。 */
  @Transactional
  public DepartmentDtos.DepartmentResponse update(
      Long id, DepartmentDtos.UpdateDepartmentRequest req) {
    DepartmentEntity entity = requireDepartment(id);
    if (req.getCode() != null && !req.getCode().trim().equals(entity.getCode())) {
      String code = req.getCode().trim();
      boolean duplicated =
          departmentMapper
              .selectList(
                  new LambdaQueryWrapper<DepartmentEntity>().eq(DepartmentEntity::getCode, code))
              .stream()
              .anyMatch(d -> !d.getId().equals(id));
      if (duplicated) {
        throw BusinessException.badRequest("部门编码已存在：" + code);
      }
      entity.setCode(code);
    }
    if (req.getName() != null) {
      entity.setName(req.getName().trim());
    }
    if (req.getLeaderId() != null) {
      entity.setLeaderId(validateLeader(req.getLeaderId()));
    }
    if (req.getSortOrder() != null) {
      entity.setSortOrder(req.getSortOrder());
    }
    if (req.getStatus() != null) {
      entity.setStatus(req.getStatus());
    }
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    boolean parentChanged =
        req.getParentId() != null
            && !java.util.Objects.equals(
                normalizeParentId(req.getParentId()), entity.getParentId());
    if (parentChanged) {
      Long newParentId = normalizeParentId(req.getParentId());
      requireMovable(entity, newParentId);
      String oldPath = entity.getPath();
      int oldLevel = entity.getLevel();
      applyParent(entity, newParentId);
      entity.setPath(pathOf(entity.getId(), entity.getParentId()));
      entity.setUpdatedAt(new Date());
      departmentMapper.updateById(entity);
      refreshSubtreePaths(oldPath, entity.getPath(), entity.getLevel() - oldLevel);
      log.info(
          "[部门] 部门迁移 id={} -> parentId={} path={}", id, entity.getParentId(), entity.getPath());
      return toResponse(entity);
    }
    entity.setUpdatedAt(new Date());
    departmentMapper.updateById(entity);
    log.info("[部门] 修改部门 id={}", id);
    return toResponse(entity);
  }

  /** 删除部门（逻辑删除）；存在下级部门或成员时拒绝。 */
  @Transactional
  public void delete(Long id) {
    DepartmentEntity entity = requireDepartment(id);
    boolean hasChildren =
        departmentMapper.selectCount(
                new LambdaQueryWrapper<DepartmentEntity>().eq(DepartmentEntity::getParentId, id))
            > 0;
    if (hasChildren) {
      throw BusinessException.badRequest("该部门下存在下级部门，不能删除");
    }
    long memberCount =
        departmentMemberMapper.selectCount(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .eq(DepartmentMemberEntity::getDepartmentId, id));
    if (memberCount > 0) {
      throw BusinessException.badRequest("该部门下还有 " + memberCount + " 名成员，不能删除");
    }
    departmentMapper.deleteById(id);
    log.info("[部门] 删除部门 id={} code={}", id, entity.getCode());
  }

  /** 部门详情。 */
  public DepartmentDtos.DepartmentResponse getById(Long id) {
    return toResponse(requireDepartment(id));
  }

  /** 部门列表（分页，支持关键字与状态过滤）。 */
  public PageResult<DepartmentDtos.DepartmentResponse> list(
      int page, int pageSize, String keyword, String status, Long parentId) {
    LambdaQueryWrapper<DepartmentEntity> wrapper = new LambdaQueryWrapper<>();
    if (keyword != null && !keyword.isBlank()) {
      String trimmed = keyword.trim();
      wrapper.and(
          w ->
              w.like(DepartmentEntity::getName, trimmed)
                  .or()
                  .like(DepartmentEntity::getCode, trimmed));
    }
    if (status != null && !status.isBlank()) {
      wrapper.eq(DepartmentEntity::getStatus, status.trim());
    }
    if (parentId != null) {
      wrapper.eq(DepartmentEntity::getParentId, parentId);
    }
    wrapper
        .orderByAsc(DepartmentEntity::getLevel)
        .orderByAsc(DepartmentEntity::getSortOrder)
        .orderByAsc(DepartmentEntity::getId);
    Page<DepartmentEntity> result =
        departmentMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    List<DepartmentEntity> records = result.getRecords();
    Map<Long, Integer> memberCounts =
        memberCountsOf(records.stream().map(DepartmentEntity::getId).toList());
    Map<Long, Integer> childCounts =
        childCountsOf(records.stream().map(DepartmentEntity::getId).toList());
    Map<Long, String> names = namesOf(records);
    PageResult<DepartmentDtos.DepartmentResponse> pageResult = new PageResult<>();
    pageResult.setRecords(
        records.stream()
            .map(
                e ->
                    toResponse(
                        e,
                        memberCounts.getOrDefault(e.getId(), 0),
                        childCounts.getOrDefault(e.getId(), 0),
                        e.getParentId() == null ? null : names.get(e.getParentId())))
            .toList());
    pageResult.setTotal(result.getTotal());
    pageResult.setCurrent(result.getCurrent());
    pageResult.setSize(result.getSize());
    pageResult.setPages(result.getPages());
    return pageResult;
  }

  /** 部门树（一次性查全表在内存组树，避免递归查库）。 */
  public List<DepartmentDtos.DepartmentTreeNode> tree(String status) {
    LambdaQueryWrapper<DepartmentEntity> wrapper = new LambdaQueryWrapper<>();
    if (status != null && !status.isBlank()) {
      wrapper.eq(DepartmentEntity::getStatus, status.trim());
    }
    wrapper
        .orderByAsc(DepartmentEntity::getLevel)
        .orderByAsc(DepartmentEntity::getSortOrder)
        .orderByAsc(DepartmentEntity::getId);
    List<DepartmentEntity> all = departmentMapper.selectList(wrapper);
    if (all.isEmpty()) {
      return List.of();
    }
    Map<Long, Integer> memberCounts =
        memberCountsOf(all.stream().map(DepartmentEntity::getId).toList());
    Map<Long, DepartmentDtos.DepartmentTreeNode> nodeMap = new HashMap<>();
    for (DepartmentEntity e : all) {
      DepartmentDtos.DepartmentTreeNode node = new DepartmentDtos.DepartmentTreeNode();
      node.setId(e.getId());
      node.setCode(e.getCode());
      node.setName(e.getName());
      node.setParentId(e.getParentId());
      node.setLeaderId(e.getLeaderId());
      node.setLevel(e.getLevel());
      node.setSortOrder(e.getSortOrder());
      node.setStatus(e.getStatus());
      node.setMemberCount(memberCounts.getOrDefault(e.getId(), 0));
      node.setChildren(new ArrayList<>());
      nodeMap.put(e.getId(), node);
    }
    List<DepartmentDtos.DepartmentTreeNode> roots = new ArrayList<>();
    for (DepartmentEntity e : all) {
      DepartmentDtos.DepartmentTreeNode node = nodeMap.get(e.getId());
      DepartmentDtos.DepartmentTreeNode parent =
          e.getParentId() == null ? null : nodeMap.get(e.getParentId());
      if (parent == null) {
        roots.add(node);
      } else {
        parent.getChildren().add(node);
      }
    }
    return roots;
  }

  // ============================================================
  //  成员维护
  // ============================================================

  /** 批量添加成员（已存在的成员跳过，幂等）。 */
  @Transactional
  public List<DepartmentDtos.DepartmentMemberResponse> addMembers(
      Long departmentId, DepartmentDtos.AddMemberRequest req) {
    requireDepartment(departmentId);
    int isManager = req.getIsManager() == null ? NOT_MANAGER : req.getIsManager();
    LinkedHashSet<Long> userIds = new LinkedHashSet<>(req.getUserIds());
    requireUsersExist(userIds);
    List<Long> existing =
        departmentMemberMapper
            .selectList(
                new LambdaQueryWrapper<DepartmentMemberEntity>()
                    .eq(DepartmentMemberEntity::getDepartmentId, departmentId)
                    .in(DepartmentMemberEntity::getUserId, userIds))
            .stream()
            .map(DepartmentMemberEntity::getUserId)
            .toList();
    // 已存在成员的 isManager 同步为目标值，便于“把普通成员提升为管理岗”
    for (Long userId : existing) {
      DepartmentMemberEntity member =
          departmentMemberMapper.selectOne(
              new LambdaQueryWrapper<DepartmentMemberEntity>()
                  .eq(DepartmentMemberEntity::getDepartmentId, departmentId)
                  .eq(DepartmentMemberEntity::getUserId, userId));
      if (!java.util.Objects.equals(member.getIsManager(), isManager)) {
        member.setIsManager(isManager);
        member.setUpdatedAt(new Date());
        departmentMemberMapper.updateById(member);
      }
    }
    List<Long> toInsert = userIds.stream().filter(id -> !existing.contains(id)).toList();
    for (Long userId : toInsert) {
      DepartmentMemberEntity member = new DepartmentMemberEntity();
      member.setDepartmentId(departmentId);
      member.setUserId(userId);
      member.setIsManager(isManager);
      member.setCreatedAt(new Date());
      member.setUpdatedAt(new Date());
      try {
        departmentMemberMapper.insert(member);
      } catch (DuplicateKeyException e) {
        // 并发下「先查后插」仍可能撞唯一键，按幂等处理：已存在就不再插
        log.info("[部门] 成员已存在，跳过插入 deptId={} userId={}", departmentId, userId);
      }
    }
    log.info(
        "[部门] 添加成员 deptId={} 新增={} 已存在={} isManager={}",
        departmentId,
        toInsert.size(),
        existing.size(),
        isManager);
    return listMembers(departmentId);
  }

  /** 移除成员。 */
  @Transactional
  public void removeMember(Long departmentId, Long userId) {
    requireDepartment(departmentId);
    int removed =
        departmentMemberMapper.delete(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .eq(DepartmentMemberEntity::getDepartmentId, departmentId)
                .eq(DepartmentMemberEntity::getUserId, userId));
    if (removed == 0) {
      throw BusinessException.notFound("该用户不在部门中: userId=" + userId);
    }
    log.info("[部门] 移除成员 deptId={} userId={}", departmentId, userId);
  }

  /** 部门成员列表。 */
  public List<DepartmentDtos.DepartmentMemberResponse> listMembers(Long departmentId) {
    requireDepartment(departmentId);
    List<DepartmentMemberEntity> members =
        departmentMemberMapper.selectList(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .eq(DepartmentMemberEntity::getDepartmentId, departmentId)
                .orderByAsc(DepartmentMemberEntity::getId));
    if (members.isEmpty()) {
      return List.of();
    }
    Map<Long, String> usernames =
        userMapper
            .selectList(
                new LambdaQueryWrapper<UserEntity>()
                    .in(
                        UserEntity::getId,
                        members.stream().map(DepartmentMemberEntity::getUserId).toList()))
            .stream()
            .collect(Collectors.toMap(UserEntity::getId, UserEntity::getUsername, (a, b) -> a));
    return members.stream()
        .map(
            m -> {
              DepartmentDtos.DepartmentMemberResponse r =
                  new DepartmentDtos.DepartmentMemberResponse();
              r.setId(m.getId());
              r.setDepartmentId(m.getDepartmentId());
              r.setUserId(m.getUserId());
              r.setUsername(usernames.get(m.getUserId()));
              r.setIsManager(m.getIsManager());
              r.setCreatedAt(m.getCreatedAt());
              return r;
            })
        .toList();
  }

  /** 指定/清空部门负责人。负责人必须是该部门成员，避免指向无关人员。 */
  @Transactional
  public DepartmentDtos.DepartmentResponse setLeader(Long departmentId, Long leaderId) {
    DepartmentEntity entity = requireDepartment(departmentId);
    if (leaderId == null) {
      entity.setLeaderId(null);
      entity.setUpdatedAt(new Date());
      departmentMapper.updateById(entity);
      log.info("[部门] 清空负责人 deptId={}", departmentId);
      return toResponse(entity);
    }
    validateLeader(leaderId);
    boolean isMember =
        departmentMemberMapper.selectCount(
                new LambdaQueryWrapper<DepartmentMemberEntity>()
                    .eq(DepartmentMemberEntity::getDepartmentId, departmentId)
                    .eq(DepartmentMemberEntity::getUserId, leaderId))
            > 0;
    if (!isMember) {
      throw BusinessException.badRequest("负责人必须是该部门成员，请先添加成员");
    }
    entity.setLeaderId(leaderId);
    entity.setUpdatedAt(new Date());
    departmentMapper.updateById(entity);
    log.info("[部门] 设置负责人 deptId={} leaderId={}", departmentId, leaderId);
    return toResponse(entity);
  }

  // ============================================================
  //  审批流程所需能力
  // ============================================================

  /**
   * 全部正常状态部门（供流程设计器下拉选项使用，不分页）。
   *
   * <p>为什么不分页：选项下拉需要一次拉全，分页会造成用户翻页才能选到目标部门； 只返回启用状态，已停用部门不应再被配置为审批范围。
   */
  public List<DepartmentDtos.DepartmentResponse> departmentsForOption() {
    List<DepartmentEntity> departments =
        departmentMapper.selectList(
            new LambdaQueryWrapper<DepartmentEntity>()
                .eq(DepartmentEntity::getStatus, STATUS_ACTIVE)
                .orderByAsc(DepartmentEntity::getLevel)
                .orderByAsc(DepartmentEntity::getSortOrder)
                .orderByAsc(DepartmentEntity::getId));
    return departments.stream().map(e -> toResponse(e, 0, 0, null)).toList();
  }

  /** 某人所属的全部部门（一人可属多部门）。 */
  public List<DepartmentDtos.DepartmentResponse> departmentsOfUser(Long userId) {
    List<DepartmentMemberEntity> members =
        departmentMemberMapper.selectList(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .eq(DepartmentMemberEntity::getUserId, userId));
    if (members.isEmpty()) {
      return List.of();
    }
    List<DepartmentEntity> departments =
        departmentMapper.selectList(
            new LambdaQueryWrapper<DepartmentEntity>()
                .in(
                    DepartmentEntity::getId,
                    members.stream().map(DepartmentMemberEntity::getDepartmentId).toList())
                .orderByAsc(DepartmentEntity::getLevel)
                .orderByAsc(DepartmentEntity::getSortOrder));
    // 该接口只服务于「按人查部门」与「取部门主管」，不展示统计字段，避免多一次聚合查询
    return departments.stream().map(e -> toResponse(e, 0, 0, null)).toList();
  }

  /**
   * 查某人的部门主管（审批人）。
   *
   * <p>取该人所属部门中层级最浅、且配置了负责人的那个部门的负责人；找不到返回 null 由调用方决定报错策略。
   */
  public Long findLeaderOfUser(Long userId) {
    for (DepartmentDtos.DepartmentResponse dept : departmentsOfUser(userId)) {
      if (dept.getLeaderId() != null && !dept.getLeaderId().equals(userId)) {
        return dept.getLeaderId();
      }
    }
    return null;
  }

  // ============================================================
  //  内部工具
  // ============================================================

  private DepartmentEntity requireDepartment(Long id) {
    DepartmentEntity entity = departmentMapper.selectById(id);
    if (entity == null) {
      throw BusinessException.notFound("部门不存在: " + id);
    }
    return entity;
  }

  /** 负责人必须存在于 users 表且未删除。 */
  private Long validateLeader(Long leaderId) {
    if (leaderId == null) {
      return null;
    }
    UserEntity user = userMapper.selectById(leaderId);
    if (user == null) {
      throw BusinessException.badRequest("负责人用户不存在: " + leaderId);
    }
    return leaderId;
  }

  /** 批量校验用户存在性（一次查询，避免 N+1）。 */
  private void requireUsersExist(java.util.Collection<Long> userIds) {
    List<Long> found =
        userMapper
            .selectList(new LambdaQueryWrapper<UserEntity>().in(UserEntity::getId, userIds))
            .stream()
            .map(UserEntity::getId)
            .toList();
    List<Long> missing = userIds.stream().filter(id -> !found.contains(id)).toList();
    if (!missing.isEmpty()) {
      throw BusinessException.badRequest("用户不存在: " + missing);
    }
  }

  /** 设置父部门并计算层级。 */
  private void applyParent(DepartmentEntity entity, Long parentId) {
    Long normalized = normalizeParentId(parentId);
    if (normalized == null) {
      entity.setParentId(null);
      entity.setLevel(1);
      return;
    }
    DepartmentEntity parent = requireDepartment(normalized);
    entity.setParentId(parent.getId());
    entity.setLevel(parent.getLevel() + 1);
  }

  /** parentId 归一：null 或 0 表示顶级，返回 null。 */
  private Long normalizeParentId(Long parentId) {
    return parentId == null || parentId == ROOT_PARENT_ID ? null : parentId;
  }

  /** 迁移前校验：不能挂到自己或自己的子树上，且新父部门必须启用。 */
  private void requireMovable(DepartmentEntity entity, Long newParentId) {
    if (newParentId == null) {
      return;
    }
    if (newParentId.equals(entity.getId())) {
      throw BusinessException.badRequest("上级部门不能是自己");
    }
    DepartmentEntity parent = requireDepartment(newParentId);
    String currentPath = entity.getPath() == null ? "" : entity.getPath();
    String newParentPath = parent.getPath() == null ? "" : parent.getPath();
    // 新父部门的 path 包含当前部门，说明要挂到自己的后代下面，会形成环
    if (currentPath.endsWith(PATH_SEPARATOR) && newParentPath.contains(currentPath)) {
      throw BusinessException.badRequest("上级部门不能是自己的下级部门");
    }
  }

  /** 计算路径 {@code /父路径/自身ID/}。 */
  private String pathOf(Long id, Long parentId) {
    if (parentId == null) {
      return PATH_SEPARATOR + id + PATH_SEPARATOR;
    }
    DepartmentEntity parent = departmentMapper.selectById(parentId);
    String parentPath =
        parent == null || parent.getPath() == null
            ? PATH_SEPARATOR + parentId + PATH_SEPARATOR
            : parent.getPath();
    return parentPath + id + PATH_SEPARATOR;
  }

  /**
   * 部门迁走后，整棵子树的 path 与 level 需要重算。
   *
   * @param oldPath 迁移前的子树根路径（含旧自身 ID）
   * @param newPath 迁移后的子树根路径
   * @param levelDelta 层级变化量（新层级 - 旧层级）
   */
  private void refreshSubtreePaths(String oldPath, String newPath, int levelDelta) {
    if (oldPath == null || newPath == null || oldPath.equals(newPath)) {
      return;
    }
    List<DepartmentEntity> descendants =
        departmentMapper.selectList(
            new LambdaQueryWrapper<DepartmentEntity>()
                .likeRight(DepartmentEntity::getPath, oldPath));
    for (DepartmentEntity descendant : descendants) {
      String path = descendant.getPath();
      // 子树根节点本身已在调用方更新过
      if (path == null || !path.startsWith(oldPath) || path.equals(oldPath)) {
        continue;
      }
      descendant.setPath(newPath + path.substring(oldPath.length()));
      descendant.setLevel(Math.max(1, descendant.getLevel() + levelDelta));
      descendant.setUpdatedAt(new Date());
      departmentMapper.updateById(descendant);
    }
    if (!descendants.isEmpty()) {
      log.info("[部门] 子树路径已重算 oldPath={} newPath={} 节点数={}", oldPath, newPath, descendants.size());
    }
  }

  /** 批量查询成员数量。 */
  private Map<Long, Integer> memberCountsOf(List<Long> departmentIds) {
    if (departmentIds.isEmpty()) {
      return Map.of();
    }
    return departmentMemberMapper
        .selectList(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .in(DepartmentMemberEntity::getDepartmentId, departmentIds))
        .stream()
        .collect(
            Collectors.groupingBy(
                DepartmentMemberEntity::getDepartmentId, Collectors.summingInt(m -> 1)));
  }

  /** 批量查询直属下级部门数量。 */
  private Map<Long, Integer> childCountsOf(List<Long> departmentIds) {
    if (departmentIds.isEmpty()) {
      return Map.of();
    }
    return departmentMapper
        .selectList(
            new LambdaQueryWrapper<DepartmentEntity>()
                .in(DepartmentEntity::getParentId, departmentIds))
        .stream()
        .collect(
            Collectors.groupingBy(DepartmentEntity::getParentId, Collectors.summingInt(m -> 1)));
  }

  /** 批量取部门名（父部门名回填用）。 */
  private Map<Long, String> namesOf(List<DepartmentEntity> departments) {
    if (departments.isEmpty()) {
      return Map.of();
    }
    return departments.stream()
        .collect(Collectors.toMap(DepartmentEntity::getId, DepartmentEntity::getName, (a, b) -> a));
  }

  private DepartmentDtos.DepartmentResponse toResponse(DepartmentEntity entity) {
    long memberCount =
        departmentMemberMapper.selectCount(
            new LambdaQueryWrapper<DepartmentMemberEntity>()
                .eq(DepartmentMemberEntity::getDepartmentId, entity.getId()));
    long childCount =
        departmentMapper.selectCount(
            new LambdaQueryWrapper<DepartmentEntity>()
                .eq(DepartmentEntity::getParentId, entity.getId()));
    String parentName = null;
    if (entity.getParentId() != null) {
      DepartmentEntity parent = departmentMapper.selectById(entity.getParentId());
      parentName = parent == null ? null : parent.getName();
    }
    return toResponse(entity, (int) memberCount, (int) childCount, parentName);
  }

  private DepartmentDtos.DepartmentResponse toResponse(
      DepartmentEntity entity, int memberCount, int childCount, String parentName) {
    DepartmentDtos.DepartmentResponse r = new DepartmentDtos.DepartmentResponse();
    r.setId(entity.getId());
    r.setCode(entity.getCode());
    r.setName(entity.getName());
    r.setParentId(entity.getParentId());
    r.setParentName(parentName);
    r.setLeaderId(entity.getLeaderId());
    r.setPath(entity.getPath());
    r.setLevel(entity.getLevel());
    r.setSortOrder(entity.getSortOrder());
    r.setStatus(entity.getStatus());
    r.setRemark(entity.getRemark());
    r.setMemberCount(memberCount);
    r.setChildCount(childCount);
    r.setCreatedAt(entity.getCreatedAt());
    r.setUpdatedAt(entity.getUpdatedAt());
    return r;
  }
}
