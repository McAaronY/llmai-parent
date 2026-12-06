package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.flowable.dto.FlowableDtos;

/**
 * 办理人选项提供者：给流程设计器的多选下拉提供「部门 / 角色 / 用户」三类选项。
 *
 * <p>为什么要合一个接口：前端选办理人时不该分别请求三个模块的列表接口，再自己拼选项； 由 app 层一次性组装，前端只渲染一个下拉。
 *
 * <p>不提供实现时接口返回空选项（不报错），此时前端只能手工填 ID。
 */
public interface AssigneeOptionProvider {

  /**
   * 取全部可选办理人选项。
   *
   * @return 部门、角色、用户三类选项
   */
  FlowableDtos.AssigneeOptionsResponse options();
}
