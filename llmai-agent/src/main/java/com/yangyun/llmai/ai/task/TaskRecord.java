package com.yangyun.llmai.ai.task;

import java.util.List;

/**
 * 任务记录（持久化实体）
 *
 * @param id 任务 ID（自增）
 * @param subject 任务标题
 * @param description 任务描述
 * @param status 当前状态
 * @param owner 当前负责人（Agent 名或 null）
 * @param blockedBy 依赖的任务 ID 列表
 * @param createdBy 创建者
 * @param createdAt 创建时间戳
 * @param updatedAt 更新时间戳
 */
public record TaskRecord(
    int id,
    String subject,
    String description,
    TaskStatus status,
    String owner,
    List<Integer> blockedBy,
    String createdBy,
    long createdAt,
    long updatedAt) {
  public TaskRecord withStatus(TaskStatus status) {
    return new TaskRecord(
        id,
        subject,
        description,
        status,
        owner,
        blockedBy,
        createdBy,
        createdAt,
        System.currentTimeMillis());
  }

  public TaskRecord withOwner(String owner) {
    return new TaskRecord(
        id,
        subject,
        description,
        status,
        owner,
        blockedBy,
        createdBy,
        createdAt,
        System.currentTimeMillis());
  }
}
