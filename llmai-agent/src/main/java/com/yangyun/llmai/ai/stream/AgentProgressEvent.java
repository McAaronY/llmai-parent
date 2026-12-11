package com.yangyun.llmai.ai.stream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yangyun.llmai.ai.dto.SubAgentResult;
import java.util.List;

/**
 * 流式对话的执行进度事件。
 *
 * <p>一次 ask 链路会按时间顺序发出一串事件，前端每收到一条就能渲染一块， 不必等整条链路跑完（长任务动辄 40s+，同步接口会被前端超时打断）。
 *
 * <p>事件类型（{@code type} 字段）：
 *
 * <ul>
 *   <li>{@code plan} — chatAgent 规划完成，告知本轮要分发给哪些 Agent； 若 chatAgent 直接回答（无需分发），{@code
 *       directAnswer=true} 且 {@code answer} 带正文
 *   <li>{@code agent_start} — 某个子 Agent 开始执行
 *   <li>{@code agent_done} — <b>核心事件</b>：某个子 Agent 执行完毕，{@code result} 携带该 Agent 的完整结果
 *       （并行执行时按完成顺序推送）
 *   <li>{@code answer} — 汇总完成，{@code answerData} 是完整的 ConversationAnswer
 *   <li>{@code error} — 链路失败
 *   <li>{@code done} — 链路正常结束
 * </ul>
 *
 * <p>为什么用「Agent 完成」而不是「token 流」作为事件粒度：子 Agent 内部还要做工具调用与多轮 LLM， 中间态对用户没有意义（用户看不懂「正在调
 * generateImage」之后的 token）； 而「某个 Agent 干完了」是用户能理解的里程碑，且天然对应界面上的一块内容。
 *
 * @param type 事件类型
 * @param targets plan 事件：计划分发的 Agent 名列表
 * @param directAnswer plan 事件：chatAgent 是否直接回答
 * @param answer plan 事件直接回答的正文，或 error 事件的错误提示
 * @param agent agent_start / agent_done 事件的 Agent 名
 * @param intent agent_start 事件：交给该 Agent 的子任务描述
 * @param result agent_done 事件：该 Agent 的完整执行结果
 * @param answerData answer 事件：完整回答对象
 * @param sessionId done 事件：本轮会话 ID
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AgentProgressEvent(
    @JsonProperty("type") String type,
    @JsonProperty("targets") List<String> targets,
    @JsonProperty("directAnswer") Boolean directAnswer,
    @JsonProperty("answer") String answer,
    @JsonProperty("agent") String agent,
    @JsonProperty("intent") String intent,
    @JsonProperty("result") SubAgentResult result,
    @JsonProperty("answerData") Object answerData,
    @JsonProperty("sessionId") String sessionId) {

  /** 事件类型常量：与前端 agent-stream-types.ts 的 StreamEvent.type 一一对应 */
  public static final String TYPE_PLAN = "plan";

  public static final String TYPE_AGENT_START = "agent_start";
  public static final String TYPE_AGENT_DONE = "agent_done";
  public static final String TYPE_ANSWER = "answer";
  public static final String TYPE_ERROR = "error";
  public static final String TYPE_DONE = "done";

  /**
   * 规划完成事件。
   *
   * @param targets 计划分发的 Agent 名列表；空列表表示不分发
   * @param directAnswer chatAgent 是否直接回答
   * @param answer 直接回答时的正文
   * @return 事件对象
   */
  public static AgentProgressEvent plan(List<String> targets, boolean directAnswer, String answer) {
    return new AgentProgressEvent(
        TYPE_PLAN, targets, directAnswer, answer, null, null, null, null, null);
  }

  /**
   * 子 Agent 开始执行事件。
   *
   * @param agent Agent 名
   * @param intent 交给该 Agent 的子任务描述
   * @return 事件对象
   */
  public static AgentProgressEvent agentStart(String agent, String intent) {
    return new AgentProgressEvent(
        TYPE_AGENT_START, null, null, null, agent, intent, null, null, null);
  }

  /**
   * 子 Agent 执行完成事件。
   *
   * @param agent Agent 名
   * @param result 该 Agent 的完整执行结果
   * @return 事件对象
   */
  public static AgentProgressEvent agentDone(String agent, SubAgentResult result) {
    return new AgentProgressEvent(
        TYPE_AGENT_DONE, null, null, null, agent, null, result, null, null);
  }

  /**
   * 汇总完成事件。
   *
   * @param answerData 完整的 ConversationAnswer
   * @return 事件对象
   */
  public static AgentProgressEvent answer(Object answerData) {
    return new AgentProgressEvent(
        TYPE_ANSWER, null, null, null, null, null, null, answerData, null);
  }

  /**
   * 失败事件。
   *
   * @param message 已转成人话的错误提示
   * @return 事件对象
   */
  public static AgentProgressEvent error(String message) {
    return new AgentProgressEvent(TYPE_ERROR, null, null, message, null, null, null, null, null);
  }

  /**
   * 正常结束事件。
   *
   * @param sessionId 本轮会话 ID
   * @return 事件对象
   */
  public static AgentProgressEvent done(String sessionId) {
    return new AgentProgressEvent(TYPE_DONE, null, null, null, null, null, null, null, sessionId);
  }
}
