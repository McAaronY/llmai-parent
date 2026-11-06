package com.yangyun.llmai.ai.memory;


/**
 * 任务状态（语义记忆必填字段）。
 *
 * <p>按 {@code docs/design/LLM_Memory.md} 的约定，状态只能沿下面这条链路流转：</p>
 * <pre>
 *   开始 ──→ 处理中 ──→ 已完成
 *     │        │  ↖        │
 *     │        ↓   重试    │
 *     └────→ 异常 ────→ 未完成
 * </pre>
 * <p>即：{@code 开始 → 处理中/异常 → 已完成/未完成}。</p>
 *
 * <p>大模型返回的状态字符串用 {@link #parse(String)} 容错解析（中英文、大小写、
 * 带解释文字都能识别）；非法跳转只在日志里告警，不阻塞业务。</p>
 */
//  (临时禁用 Lombok，手动声明 log)
public enum TaskStatus {

    /** 任务刚开始（本会话第一条语义记忆） */
    START("开始"),
    /** 正在处理中（还缺信息 / 等工具结果 / 等前端回喂） */
    PROCESSING("处理中"),
    /** 出现异常（工具失败、大模型调用失败、参数不合法等） */
    EXCEPTION("异常"),
    /** 已完成（用户目标达成） */
    DONE("已完成"),
    /** 未完成（用户放弃 / 超轮次 / 明确做不到） */
    UNDONE("未完成");

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TaskStatus.class);

    private final String label;

    TaskStatus(String label) {
        this.label = label;
    }

    /** 中文标签，给大模型看的就是这个词 */
    public String label() {
        return label;
    }

    /** 是否终态（已完成 / 未完成） */
    public boolean isFinished() {
        return this == DONE || this == UNDONE;
    }

    /**
     * 能否从当前状态流转到 next。
     * 终态允许被"新任务"重新打开（回到 开始/处理中），因为同一 sessionId 可能继续追问。
     */
    public boolean canMoveTo(TaskStatus next) {
        if (next == null) {
            return false;
        }
        return switch (this) {
            case START -> next == PROCESSING || next == EXCEPTION || next == DONE || next == UNDONE;
            case PROCESSING -> next != START;
            case EXCEPTION -> next == PROCESSING || next == DONE || next == UNDONE || next == EXCEPTION;
            case DONE, UNDONE -> next == START || next == PROCESSING || next == EXCEPTION;
        };
    }

    /**
     * 容错解析：支持中文标签、枚举名、常见同义词（done/completed/finished、failed/error...）。
     *
     * @return 解析不出时返回 null，由调用方决定兜底状态
     */
    public static TaskStatus parse(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        for (TaskStatus status : values()) {
            if (text.equalsIgnoreCase(status.label()) || text.equalsIgnoreCase(status.name())) {
                return status;
            }
        }
        String lower = text.toLowerCase();
        if (containsAny(lower, "开始", "start", "begin", "新任务")) {
            return START;
        }
        if (containsAny(lower, "异常", "失败", "错误", "error", "exception", "fail", "timeout")) {
            return EXCEPTION;
        }
        if (containsAny(lower, "未完成", "做不到", "放弃", "undone", "incomplete", "abort", "cancel")) {
            return UNDONE;
        }
        if (containsAny(lower, "已完成", "完成", "结束", "done", "finish", "complet", "success")) {
            return DONE;
        }
        if (containsAny(lower, "处理中", "进行中", "等待", "processing", "running", "pending", "progress")) {
            return PROCESSING;
        }
        // 只包含中文关键字的长句（例如 "任务已完成，等待用户确认"）
        if (text.contains("已完成")) {
            return DONE;
        }
        if (text.contains("未完成")) {
            return UNDONE;
        }
        if (text.contains("异常")) {
            return EXCEPTION;
        }
        if (text.contains("开始")) {
            return START;
        }
        return null;
    }

    /** 解析失败时打日志并回退到 fallback（记忆层不能因为一个状态词把整条链路打断） */
    public static TaskStatus parseOr(String raw, TaskStatus fallback, String sessionId) {
        TaskStatus parsed = parse(raw);
        if (parsed == null) {
            log.warn("⚠️ 语义记忆状态无法识别: '{}'（sessionId={}），回退为 {}", raw, sessionId, fallback.label());
            return fallback;
        }
        return parsed;
    }

    private static boolean containsAny(String text, String... keys) {
        for (String key : keys) {
            if (text.contains(key)) {
                return true;
            }
        }
        return false;
    }
}
