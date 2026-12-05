package com.yangyun.llmai.flowable.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableCcRecordEntity;
import com.yangyun.llmai.flowable.mapper.FlowableCcRecordMapper;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 流程知会/抄送服务。
 *
 * <p>抄送只做信息触达，不产生待办任务：记录「某人被抄送了某个流程实例」，接收人可在抄送列表查看并标记已读。
 *
 * <p>幂等：同一 (流程实例, 任务, 接收人) 只会有一条记录，重复抄送直接返回已有记录，不报错。 给发起人自己抄送时跳过（自己发给自己无意义）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class CcService {

  /** 已读。 */
  private static final int READ = 1;

  /** 未读。 */
  private static final int UNREAD = 0;

  private final ProcessEngine processEngine;
  private final FlowableCcRecordMapper ccRecordMapper;

  /**
   * 发起抄送。
   *
   * @param processInstanceId 流程实例 ID（必填且必须存在）
   * @param req 抄送请求；taskId 非空时按任务抄送
   * @return 实际新建的抄送记录
   */
  public FlowableDtos.CcCreateResponse create(
      String processInstanceId, FlowableDtos.CcRequest req) {
    String senderId = CurrentUser.id();
    ProcessInstance instance = requireInstance(processInstanceId);
    String definitionKey = resolveDefinitionKey(instance.getProcessDefinitionId());
    String taskId = trimToNull(req.getTaskId());
    String activityId = null;
    if (taskId != null) {
      Task task = processEngine.getTaskService().createTaskQuery().taskId(taskId).singleResult();
      if (task == null) {
        throw new BusinessException(404, "任务不存在或已完成: " + taskId);
      }
      if (!processInstanceId.equals(task.getProcessInstanceId())) {
        throw new BusinessException(400, "任务不属于该流程实例: " + taskId);
      }
      activityId = task.getTaskDefinitionKey();
    }
    Set<String> receivers = new LinkedHashSet<>();
    for (String raw : req.getReceiverIds()) {
      String receiver = trimToNull(raw);
      if (receiver == null || receiver.equals(senderId)) {
        continue;
      }
      receivers.add(receiver);
    }
    if (receivers.isEmpty()) {
      throw new BusinessException(400, "抄送接收人不能为空（或全部为抄送人自己）");
    }
    List<FlowableDtos.CcRecordResponse> created = new ArrayList<>();
    int skipped = 0;
    for (String receiver : receivers) {
      FlowableCcRecordEntity record =
          insertIfAbsent(
              processInstanceId,
              definitionKey,
              taskId,
              activityId,
              senderId,
              receiver,
              trimToNull(req.getContent()));
      if (record == null) {
        skipped++;
        continue;
      }
      created.add(toResponse(record));
    }
    log.info(
        "流程抄送完成: instanceId={} taskId={} sender={} 接收人={} 新增={} 已存在={}",
        processInstanceId,
        taskId,
        senderId,
        receivers.size(),
        created.size(),
        skipped);
    FlowableDtos.CcCreateResponse r = new FlowableDtos.CcCreateResponse();
    r.setProcessInstanceId(processInstanceId);
    r.setCreated(created);
    r.setSkipped(skipped);
    return r;
  }

  /** 幂等插入：已存在或唯一键冲突时返回 null。 */
  private FlowableCcRecordEntity insertIfAbsent(
      String processInstanceId,
      String definitionKey,
      String taskId,
      String activityId,
      String senderId,
      String receiverId,
      String content) {
    // 先查：流程级抄送的 task_id 为 NULL，而 MySQL 唯一索引不约束 NULL（多行 NULL 不算重复），
    // 单靠 uk_flowable_cc_records 兜不住重复抄送，必须先在代码层去重
    FlowableCcRecordEntity existing = findRecord(processInstanceId, taskId, receiverId);
    if (existing != null) {
      log.info(
          "抄送记录已存在，跳过重复插入: instanceId={} taskId={} receiver={}",
          processInstanceId,
          taskId,
          receiverId);
      return null;
    }
    FlowableCcRecordEntity entity = new FlowableCcRecordEntity();
    entity.setProcessInstanceId(processInstanceId);
    entity.setProcessDefinitionKey(definitionKey);
    entity.setTaskId(taskId);
    entity.setActivityId(activityId);
    entity.setSenderId(senderId);
    entity.setReceiverId(receiverId);
    entity.setContent(content);
    entity.setReadStatus(UNREAD);
    try {
      ccRecordMapper.insert(entity);
      return entity;
    } catch (DuplicateKeyException e) {
      // 并发下先查后插仍可能撞唯一键（task_id 非 NULL 时），按幂等处理
      log.info("抄送记录并发已存在，跳过重复插入: instanceId={} receiver={}", processInstanceId, receiverId);
      return null;
    }
  }

  private FlowableCcRecordEntity findRecord(
      String processInstanceId, String taskId, String receiverId) {
    return ccRecordMapper.selectOne(
        new LambdaQueryWrapper<FlowableCcRecordEntity>()
            .eq(FlowableCcRecordEntity::getProcessInstanceId, processInstanceId)
            .eq(taskId != null, FlowableCcRecordEntity::getTaskId, taskId)
            .isNull(taskId == null, FlowableCcRecordEntity::getTaskId)
            .eq(FlowableCcRecordEntity::getReceiverId, receiverId));
  }

  /** 某流程实例的全部抄送记录（按时间正序）。 */
  public List<FlowableDtos.CcRecordResponse> listByInstance(String processInstanceId) {
    return ccRecordMapper
        .selectList(
            new LambdaQueryWrapper<FlowableCcRecordEntity>()
                .eq(FlowableCcRecordEntity::getProcessInstanceId, processInstanceId)
                .orderByAsc(FlowableCcRecordEntity::getId))
        .stream()
        .map(this::toResponse)
        .toList();
  }

  /** 我的抄送列表（分页，可按已读状态过滤）。接收人取当前登录用户。 */
  public PageResult<FlowableDtos.CcRecordResponse> pageMine(FlowableDtos.CcQuery query) {
    String receiverId = CurrentUser.id();
    int page = PageQuery.normalizePage(query.getPage() == null ? 1 : query.getPage());
    int pageSize =
        PageQuery.normalizePageSize(
            query.getPageSize() == null ? PageQuery.DEFAULT_PAGE_SIZE : query.getPageSize());
    IPage<FlowableCcRecordEntity> result =
        ccRecordMapper.selectPage(
            new Page<>(page, pageSize),
            new LambdaQueryWrapper<FlowableCcRecordEntity>()
                .eq(FlowableCcRecordEntity::getReceiverId, receiverId)
                .eq(
                    query.getReadStatus() != null,
                    FlowableCcRecordEntity::getReadStatus,
                    query.getReadStatus())
                .orderByDesc(FlowableCcRecordEntity::getId));
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 标记抄送已读。
   *
   * @param id 抄送记录 ID；只能标记发给当前用户的记录
   */
  public FlowableDtos.CcRecordResponse markRead(Long id) {
    String receiverId = CurrentUser.id();
    FlowableCcRecordEntity entity = ccRecordMapper.selectById(id);
    if (entity == null) {
      throw new BusinessException(404, "抄送记录不存在: " + id);
    }
    if (!receiverId.equals(entity.getReceiverId())) {
      throw new BusinessException(403, "无权标记他人抄送记录");
    }
    if (Integer.valueOf(READ).equals(entity.getReadStatus())) {
      return toResponse(entity);
    }
    entity.setReadStatus(READ);
    entity.setReadAt(new Date());
    ccRecordMapper.updateById(entity);
    log.info("抄送已标记已读: id={} receiver={}", id, receiverId);
    return toResponse(entity);
  }

  private ProcessInstance requireInstance(String processInstanceId) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(processInstanceId)
            .singleResult();
    if (instance == null) {
      throw new BusinessException(404, "流程实例不存在或已结束: " + processInstanceId);
    }
    return instance;
  }

  private String resolveDefinitionKey(String definitionId) {
    ProcessDefinition definition =
        processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionId(definitionId)
            .singleResult();
    if (definition == null) {
      throw new BusinessException(404, "流程定义不存在: " + definitionId);
    }
    return definition.getKey();
  }

  private FlowableDtos.CcRecordResponse toResponse(FlowableCcRecordEntity e) {
    FlowableDtos.CcRecordResponse r = new FlowableDtos.CcRecordResponse();
    r.setId(e.getId());
    r.setProcessInstanceId(e.getProcessInstanceId());
    r.setProcessDefinitionKey(e.getProcessDefinitionKey());
    r.setTaskId(e.getTaskId());
    r.setActivityId(e.getActivityId());
    r.setSenderId(e.getSenderId());
    r.setReceiverId(e.getReceiverId());
    r.setContent(e.getContent());
    r.setReadStatus(e.getReadStatus());
    r.setReadAt(e.getReadAt());
    r.setCreatedAt(e.getCreatedAt());
    return r;
  }

  private String trimToNull(String s) {
    if (s == null) {
      return null;
    }
    String trimmed = s.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
