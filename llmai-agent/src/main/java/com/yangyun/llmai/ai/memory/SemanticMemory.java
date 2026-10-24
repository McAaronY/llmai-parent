package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 语义记忆实体（一个 sessionId + Agent 一条，<b>随对话轮次不断累计</b>）。
 *
 * <p>区别于 {@link MemoryEntry}（原始对话流水，仅在语义记忆关闭时当滑动窗口用），
 * 语义记忆是<b>整场对话提炼后的结果</b>：</p>
 * <ul>
 *   <li>{@link #summary} —— 全量累计总结：从第一问到当前问，用户问过什么、助手答过什么，
 *       每轮都在上一版基础上追加，不会被本轮内容覆盖掉</li>
 *   <li>{@link #turns} —— 逐轮问答要点（{@link SemanticTurn}），一次问答一条，
 *       最多保留 {@link SemanticMemoryBudget#maxTurns()} 轮</li>
 *   <li>{@link #facts} —— 累计关键事实（跨轮去重合并）</li>
 *   <li>{@link #task} / {@link #status} / {@link #nextActions} / {@link #error} —— 当前任务进展</li>
 * </ul>
 *
 * <p>下一轮提问时，这些内容会被渲染成<b>一条 assistant 消息</b>发给大模型
 * （见 {@link SemanticMemoryCodec#renderHistoryMessage}），
 * 于是大模型只需要三条消息就能知道全部历史：
 * system（人设 + 协议）、assistant（整场对话的语义总结）、user（本轮提问）。</p>
 *
 * <p>合并逻辑集中在 {@link #accumulateFrom}：本轮的语义增量由大模型给出，
 * 累计动作由后端完成，模型只写本轮就够，不会因为模型偷懒而丢历史。</p>
 */
public class SemanticMemory {

    /** 关联的会话 ID（需求5：语义记忆必须挂到 sessionId 上，便于追踪） */
    private String sessionId;

    /** 归属 Agent 名 */
    private String agentName;

    /** 当前任务（一句话描述，例如「查询北京明天天气」） */
    private String task;

    /** 任务状态：开始 → 处理中/异常 → 已完成/未完成 */
    private TaskStatus status = TaskStatus.START;

    /** 本轮用户语义：提炼后的用户意图（不是原话） */
    private String userIntent;

    /** 本轮助手语义：本轮大模型回复的要点摘要 */
    private String assistantSummary;

    /** 累计总结：整场对话（含本轮）的连贯语义描述，每轮在原基础上追加，不覆盖历史 */
    private String summary;

    /** 逐轮问答要点：本会话到目前为止每一次「用户问 + 助手答」的提炼结果，按轮次累计 */
    private List<SemanticTurn> turns = new ArrayList<>();

    /** 关键事实：已经确定的参数 / 工具结果 / 约束条件（跨轮累计去重） */
    private List<String> facts = new ArrayList<>();

    /** 待办：下一步还缺什么（空表示可以给用户最终答案了） */
    private List<String> nextActions = new ArrayList<>();

    /** 异常说明（status=异常 时才有值） */
    private String error;

    /** 谁写的这条记忆 */
    private SemanticMemorySource source = SemanticMemorySource.SYSTEM;

    /** 第几版（每次写入 +1，方便前端判断记忆有没有更新） */
    private int version;

    /** 第几轮提问（由 {@link SemanticMemoryService#prepareForQuestion} 递增，一轮问答对应一条 turn） */
    private int round;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();

    public SemanticMemory() {
    }

    public SemanticMemory(String sessionId, String agentName) {
        this.sessionId = sessionId;
        this.agentName = agentName;
    }

    /** 新建一条「开始」状态的语义记忆（本会话第一条提问时写，还没有任何问答要点） */
    public static SemanticMemory startTask(String sessionId, String agentName, String task) {
        SemanticMemory memory = new SemanticMemory(sessionId, agentName);
        memory.task = task;
        memory.userIntent = task;
        memory.summary = "任务已开始：" + (task == null ? "" : task);
        memory.status = TaskStatus.START;
        memory.source = SemanticMemorySource.SYSTEM;
        return memory;
    }

    @JsonIgnore
    public boolean hasContent() {
        return notBlank(task) || notBlank(summary) || notBlank(userIntent) || !facts.isEmpty();
    }

    /** 有没有可以交给大模型的历史（首轮提问时还没有任何问答要点，返回 false） */
    @JsonIgnore
    public boolean hasHistory() {
        return !turns.isEmpty();
    }

    /** 当前轮号的逐轮要点（没有则返回 null） */
    @JsonIgnore
    public SemanticTurn turnOfCurrentRound() {
        return turnFor(round);
    }

    /** 第 targetRound 轮的问答要点（没记下则返回 null） */
    @JsonIgnore
    public SemanticTurn turnFor(int targetRound) {
        for (SemanticTurn turn : turns) {
            if (turn.sameRound(targetRound)) {
                return turn;
            }
        }
        return null;
    }

    /** 第 round 轮是否已经记下问答要点（用于判断「本轮已经答过」以及新提问要不要开新一轮） */
    @JsonIgnore
    public boolean hasTurnFor(int targetRound) {
        for (SemanticTurn turn : turns) {
            if (turn.sameRound(targetRound)) {
                return true;
            }
        }
        return false;
    }

    /** 状态是否已经是终态（终态后又被提问，说明是新任务，状态会退回「开始/处理中」） */
    @JsonIgnore
    public boolean isFinished() {
        return status != null && status.isFinished();
    }

    /**
     * 把本轮的语义增量并进「整场对话的累计语义」里（在 {@code this} 上原地修改）。
     *
     * <p>规则都是为了让历史只增不减：</p>
     * <ol>
     *   <li>逐轮要点：先继承 {@code previous} 的全部轮次，再按轮次写入本轮 ——
     *       同一轮已有要点（系统兜底写的那条）时<b>覆盖</b>它，所以异步补写只会提炼、不会重复；</li>
     *   <li>累计总结：模型写了就用模型的（它负责把整场对话串成一段话）；没写时后端把逐轮要点串成一段，
     *       所以「整场对话都被总结」不依赖模型自觉；</li>
     *   <li>关键事实：旧前新后、去重、按预算裁剪；</li>
     *   <li>任务名 / 待办 / 异常：本轮没给就沿用上一次的，不能因为一轮没写就清空。</li>
     * </ol>
     *
     * @param previous 上一版累计语义记忆；null 表示本会话第一次写
     * @param budget   长度预算
     */
    public void accumulateFrom(SemanticMemory previous, SemanticMemoryBudget budget) {
        if (previous == null) {
            return;
        }
        // 1. 逐轮要点：继承历史轮次
        List<SemanticTurn> mergedTurns = new ArrayList<>();
        for (SemanticTurn old : previous.turns) {
            upsertTurn(mergedTurns, old);
        }
        // 2. 写入本轮要点（按轮号归位：同一轮已有要点则覆盖，所以系统兜底那条会被后续的提炼替换）
        SemanticTurn currentTurn = new SemanticTurn(round, userIntent, assistantSummary,
                status == null ? null : status.label());
        if (!currentTurn.isEmpty()) {
            upsertTurn(mergedTurns, currentTurn);
        }
        this.turns = trimTail(mergedTurns, budget.maxTurns());

        // 3. 累计总结：模型写了就用模型的；没写时后端按逐轮要点自己拼，保证总结永远不缺内容
        if (notBlank(summary)) {
            this.summary = cut(summary.trim(), budget.maxSummaryChars());
        } else {
            this.summary = cut(summarize(this.turns), budget.maxSummaryChars());
        }

        // 4. 关键事实累计去重（旧的在前）
        this.facts = mergeTexts(previous.facts, facts, budget.maxHistoryFacts());
        // 5. 待办以本轮为准，本轮没提就沿用上一版
        if (this.nextActions.isEmpty()) {
            this.nextActions = new ArrayList<>(previous.nextActions);
        }
        // 6. 任务名与异常原因：本轮没提取出来就沿用上一次的，不能因为一轮没写就清空
        if (!notBlank(error)) {
            this.error = previous.error;
        }
        if (!notBlank(task)) {
            this.task = notBlank(previous.task) ? previous.task : briefFromSummary(this.summary);
        }
    }

    /** 按长度预算裁剪各字段（写库前调用，防止 prompt 被撑爆） */
    public void applyBudget(SemanticMemoryBudget budget) {
        this.task = cut(this.task, budget.maxChars());
        this.userIntent = cut(this.userIntent, budget.maxChars());
        this.assistantSummary = cut(this.assistantSummary, budget.maxChars());
        this.summary = cut(this.summary, budget.maxSummaryChars());
        this.error = cut(this.error, budget.maxChars());
        // 关键事实是跨轮累计的，按累计上限裁；待办只代表本轮，按单轮上限裁
        this.facts = cutList(this.facts, budget.maxHistoryFacts(), budget.maxChars());
        this.nextActions = cutList(this.nextActions, budget.maxItems(), budget.maxChars());
        List<SemanticTurn> cutTurns = new ArrayList<>();
        for (SemanticTurn turn : this.turns) {
            cutTurns.add(new SemanticTurn(turn.round(),
                    cut(turn.user(), budget.maxChars()),
                    cut(turn.assistant(), budget.maxChars()),
                    turn.status()));
        }
        this.turns = trimTail(cutTurns, budget.maxTurns());
    }

    /** 深拷贝：内存版存储返回副本给外部，避免调用方改到存储里的对象 */
    public SemanticMemory copy() {
        SemanticMemory copy = new SemanticMemory(sessionId, agentName);
        copy.task = task;
        copy.status = status;
        copy.userIntent = userIntent;
        copy.assistantSummary = assistantSummary;
        copy.summary = summary;
        copy.turns = new ArrayList<>(turns);
        copy.facts = new ArrayList<>(facts);
        copy.nextActions = new ArrayList<>(nextActions);
        copy.error = error;
        copy.source = source;
        copy.version = version;
        copy.round = round;
        copy.createdAt = createdAt;
        copy.updatedAt = updatedAt;
        return copy;
    }

    @Override
    public String toString() {
        return "SemanticMemory{sessionId='%s', agent='%s', task='%s', status=%s, version=%d, round=%d, turns=%d}"
                .formatted(sessionId, agentName, task, status, version, round, turns.size());
    }

    // ==================== 内部工具 ====================

    /** 同一轮只留一条：已有就替换（异步补写会覆盖系统兜底那条），没有就按轮次顺序追加 */
    private static void upsertTurn(List<SemanticTurn> list, SemanticTurn turn) {
        if (turn == null || turn.isEmpty()) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).sameRound(turn.round())) {
                list.set(i, turn);
                return;
            }
        }
        list.add(turn);
    }

    /** 把逐轮要点串成一段累计总结（模型没写 summary 时的兜底） */
    private static String summarize(List<SemanticTurn> turns) {
        StringBuilder sb = new StringBuilder();
        for (SemanticTurn turn : turns) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(describeTurn(turn));
        }
        return sb.toString();
    }

    /** 一句话描述本轮问答（模型没写累计总结时用它拼出整场对话的总结） */
    private static String describeTurn(SemanticTurn turn) {
        return "第%d轮：用户「%s」；助手「%s」。".formatted(turn.round(),
                turn.user() == null ? "" : turn.user().trim(),
                turn.assistant() == null ? "" : turn.assistant().trim());
    }

    private static String briefFromSummary(String summary) {
        if (!notBlank(summary)) {
            return null;
        }
        String one = summary.replaceAll("\\s+", " ").trim();
        int stop = one.indexOf('。');
        String first = stop > 0 ? one.substring(0, stop) : one;
        return first.length() <= 40 ? first : first.substring(0, 40) + "...";
    }

    /** 旧前新后合并并去重，超出 maxItems 丢最旧 */
    private static List<String> mergeTexts(List<String> previous, List<String> current, int maxItems) {
        List<String> merged = new ArrayList<>();
        appendDistinct(merged, previous, maxItems);
        appendDistinct(merged, current, maxItems);
        return merged;
    }

    private static void appendDistinct(List<String> target, List<String> source, int maxItems) {
        if (source == null) {
            return;
        }
        for (String item : source) {
            String text = item == null ? "" : item.trim();
            if (text.isEmpty() || containsText(target, text)) {
                continue;
            }
            target.add(text);
        }
        while (target.size() > maxItems) {
            target.remove(0);
        }
    }

    private static boolean containsText(List<String> list, String text) {
        for (String item : list) {
            if (item.equalsIgnoreCase(text)) {
                return true;
            }
        }
        return false;
    }

    /** 只保留最后 maxItems 条（丢最旧） */
    private static <T> List<T> trimTail(List<T> list, int maxItems) {
        if (list.size() <= maxItems) {
            return list;
        }
        return new ArrayList<>(list.subList(list.size() - maxItems, list.size()));
    }

    private static List<String> cutList(List<String> list, int maxItems, int maxChars) {
        List<String> result = new ArrayList<>();
        if (list == null) {
            return result;
        }
        for (String item : list) {
            String text = cut(item, maxChars);
            if (text != null && !text.isBlank()) {
                result.add(text.trim());
            }
            if (result.size() >= maxItems) {
                break;
            }
        }
        return result;
    }

    private static String cut(String text, int maxChars) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars) + "...";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    // ==================== 手动 getter/setter（替代 Lombok @Getter/@Setter） ====================

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getAgentName() { return agentName; }
    public void setAgentName(String agentName) { this.agentName = agentName; }

    public String getTask() { return task; }
    public void setTask(String task) { this.task = task; }

    public TaskStatus getStatus() { return status; }
    public void setStatus(TaskStatus status) { this.status = status; }

    public String getUserIntent() { return userIntent; }
    public void setUserIntent(String userIntent) { this.userIntent = userIntent; }

    public String getAssistantSummary() { return assistantSummary; }
    public void setAssistantSummary(String assistantSummary) { this.assistantSummary = assistantSummary; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public List<SemanticTurn> getTurns() { return turns; }
    public void setTurns(List<SemanticTurn> turns) { this.turns = turns; }

    public List<String> getFacts() { return facts; }
    public void setFacts(List<String> facts) { this.facts = facts; }

    public List<String> getNextActions() { return nextActions; }
    public void setNextActions(List<String> nextActions) { this.nextActions = nextActions; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public SemanticMemorySource getSource() { return source; }
    public void setSource(SemanticMemorySource source) { this.source = source; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
