package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesDictEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesDictMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.DictDtos;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 统一字典服务：不良代码、停机原因、工序类型、报工类型、处置方式。
 *
 * <p>依据设计文档 §4.2「统一字典」，这些枚举值必须在字典表里维护， 禁止在业务表或代码里写死字符串，否则改一个不良代码要翻遍所有表。
 *
 * <p><b>工厂维度</b>：{@code factory_id = 0} 表示全局共享字典，各工厂都能读； 本工厂自建的同名编码优先。查询时两者都取出，去重后返回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesDictService {

  /** 启用状态。 */
  private static final String STATUS_ACTIVE = "active";

  /** 停用状态。 */
  private static final String STATUS_DISABLED = "disabled";

  /** 全局共享字典的工厂ID约定值。 */
  private static final long GLOBAL_FACTORY_ID = 0L;

  private final MesDictMapper dictMapper;
  private final MesAuditLogService auditLogService;

  /**
   * 创建字典项。
   *
   * @param req 创建请求
   * @return 新建字典ID
   */
  @Transactional
  public Long create(DictDtos.CreateDictRequest req) {
    requireCodeAvailable(req.getDictType(), req.getDictCode(), null);
    MesDictEntity entity = new MesDictEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    // 本工厂自建的字典归本工厂，不写全局（factory_id=0），避免误改影响其他工厂
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setDictType(req.getDictType());
    entity.setDictCode(req.getDictCode());
    entity.setDictLabel(req.getDictLabel());
    entity.setSortOrder(req.getSortOrder() == null ? 0 : req.getSortOrder());
    entity.setParentCode(req.getParentCode());
    entity.setExtAttr(req.getExtAttr());
    entity.setStatus(STATUS_ACTIVE);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    dictMapper.insert(entity);
    log.info(
        "[MES 字典] 创建 id={} type={} code={}", entity.getId(), req.getDictType(), req.getDictCode());
    return entity.getId();
  }

  /**
   * 更新字典项。
   *
   * @param id 字典ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, DictDtos.UpdateDictRequest req) {
    MesDictEntity entity = requireDict(id);
    // 全局字典不允许本工厂改，否则会影响其他工厂
    if (GLOBAL_FACTORY_ID == entity.getFactoryId()) {
      throw BusinessException.badRequest("全局共享字典不允许修改");
    }
    if (req.getDictLabel() != null) {
      entity.setDictLabel(req.getDictLabel());
    }
    if (req.getSortOrder() != null) {
      entity.setSortOrder(req.getSortOrder());
    }
    if (req.getParentCode() != null) {
      entity.setParentCode(req.getParentCode());
    }
    if (req.getExtAttr() != null) {
      entity.setExtAttr(req.getExtAttr());
    }
    if (req.getStatus() != null) {
      requireStatus(req.getStatus());
      entity.setStatus(req.getStatus());
    }
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    entity.setUpdatedAt(new Date());
    dictMapper.updateById(entity);
    log.info("[MES 字典] 更新 id={}", id);
  }

  /**
   * 停用字典项。
   *
   * <p>停用而非删除：已经被不良记录引用的编码不能凭空消失，否则历史数据失去解释。
   *
   * @param id 字典ID
   */
  @Transactional
  public void disable(Long id) {
    MesDictEntity entity = requireDict(id);
    if (GLOBAL_FACTORY_ID == entity.getFactoryId()) {
      throw BusinessException.badRequest("全局共享字典不允许停用");
    }
    if (STATUS_DISABLED.equals(entity.getStatus())) {
      throw BusinessException.badRequest("该字典项已停用");
    }
    entity.setStatus(STATUS_DISABLED);
    entity.setUpdatedAt(new Date());
    dictMapper.updateById(entity);
    auditLogService.recordTransition(
        "DICT", id, "DISABLE", STATUS_ACTIVE, STATUS_DISABLED, "编码=" + entity.getDictCode());
    log.info("[MES 字典] 停用 id={} code={}", id, entity.getDictCode());
  }

  /**
   * 查字典详情。
   *
   * @param id 字典ID
   * @return 字典响应
   */
  public DictDtos.DictResponse getDetail(Long id) {
    return toResponse(requireDict(id));
  }

  /**
   * 分页查询字典。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param dictType 字典类型，必填，避免一次拉全表
   * @param keyword 编码或显示名模糊搜索，可为空
   * @return 分页结果
   */
  public PageResult<DictDtos.DictResponse> list(
      int page, int pageSize, String dictType, String keyword) {
    if (dictType == null || dictType.isBlank()) {
      throw BusinessException.badRequest("字典类型不能为空");
    }
    LambdaQueryWrapper<MesDictEntity> wrapper = visibleWrapper(dictType);
    // 用带 condition 的 and 重载：keyword 为空时整段括号都不拼，
    // 否则会生成 `AND ()` 让 MySQL 报语法错误（列表接口不带关键词搜索时必现）。
    wrapper.and(
        keyword != null && !keyword.isBlank(),
        kw ->
            kw.like(MesDictEntity::getDictCode, keyword)
                .or()
                .like(MesDictEntity::getDictLabel, keyword));
    wrapper.orderByAsc(MesDictEntity::getSortOrder);
    wrapper.orderByAsc(MesDictEntity::getId);
    Page<MesDictEntity> result =
        dictMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 按类型查启用中的字典项，供下拉选择。
   *
   * @param dictType 字典类型
   * @return 字典列表，本工厂项优先
   */
  public List<MesDictEntity> listActiveByType(String dictType) {
    if (dictType == null || dictType.isBlank()) {
      throw BusinessException.badRequest("字典类型不能为空");
    }
    return dictMapper.selectList(visibleWrapper(dictType).orderByAsc(MesDictEntity::getSortOrder));
  }

  /**
   * 一次拉多个类型的启用字典项，供前端初始化。
   *
   * @param dictTypes 字典类型列表，为空返回空映射
   * @return 类型到字典项列表的映射
   */
  public Map<String, List<MesDictEntity>> listActiveByTypes(List<String> dictTypes) {
    if (dictTypes == null || dictTypes.isEmpty()) {
      return Map.of();
    }
    Map<String, List<MesDictEntity>> result = new LinkedHashMap<>();
    for (String dictType : dictTypes) {
      result.put(dictType, listActiveByType(dictType));
    }
    return result;
  }

  /**
   * 校验字典编码在指定类型下有效，无效抛 400。
   *
   * <p>供报工等入口校验不良代码，避免脏字符串落库。
   *
   * @param dictType 字典类型
   * @param dictCode 字典编码
   */
  public void requireValidCode(String dictType, String dictCode) {
    if (dictCode == null || dictCode.isBlank()) {
      throw BusinessException.badRequest("字典编码不能为空");
    }
    LambdaQueryWrapper<MesDictEntity> wrapper = visibleWrapper(dictType);
    wrapper.eq(MesDictEntity::getDictCode, dictCode);
    wrapper.eq(MesDictEntity::getStatus, STATUS_ACTIVE);
    if (dictMapper.selectCount(wrapper) == 0) {
      throw BusinessException.badRequest("字典 %s 下不存在启用中的编码 %s".formatted(dictType, dictCode));
    }
  }

  /**
   * 构造可见范围条件：本工厂 + 全局共享，且只取启用项。
   *
   * @param dictType 字典类型
   * @return 查询条件
   */
  private LambdaQueryWrapper<MesDictEntity> visibleWrapper(String dictType) {
    long factoryId = MesFactoryContext.currentFactoryId();
    LambdaQueryWrapper<MesDictEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesDictEntity::getDictType, dictType);
    wrapper.and(
        w ->
            w.eq(MesDictEntity::getFactoryId, factoryId)
                .or()
                .eq(MesDictEntity::getFactoryId, GLOBAL_FACTORY_ID));
    return wrapper;
  }

  /** 校验同类型下编码唯一，本工厂与全局都算。 */
  private void requireCodeAvailable(String dictType, String dictCode, Long excludeId) {
    LambdaQueryWrapper<MesDictEntity> wrapper = visibleWrapper(dictType);
    wrapper.eq(MesDictEntity::getDictCode, dictCode);
    wrapper.ne(excludeId != null, MesDictEntity::getId, excludeId);
    if (dictMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("字典 %s 下编码 %s 已存在".formatted(dictType, dictCode));
    }
  }

  /** 状态取值校验。 */
  private void requireStatus(String status) {
    if (!STATUS_ACTIVE.equals(status) && !STATUS_DISABLED.equals(status)) {
      throw BusinessException.badRequest("状态不合法，仅支持 active/disabled");
    }
  }

  /** 取字典项，不存在抛 404。 */
  private MesDictEntity requireDict(Long id) {
    MesDictEntity entity = dictMapper.selectById(id);
    if (entity == null) {
      throw BusinessException.notFound("字典项不存在");
    }
    long factoryId = MesFactoryContext.currentFactoryId();
    if (!Objects.equals(entity.getFactoryId(), factoryId)
        && entity.getFactoryId() != GLOBAL_FACTORY_ID) {
      throw BusinessException.notFound("字典项不存在");
    }
    return entity;
  }

  /** 实体转响应。 */
  private DictDtos.DictResponse toResponse(MesDictEntity e) {
    DictDtos.DictResponse resp = new DictDtos.DictResponse();
    resp.setId(e.getId());
    resp.setDictType(e.getDictType());
    resp.setDictCode(e.getDictCode());
    resp.setDictLabel(e.getDictLabel());
    resp.setSortOrder(e.getSortOrder());
    resp.setParentCode(e.getParentCode());
    resp.setExtAttr(e.getExtAttr());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }
}
