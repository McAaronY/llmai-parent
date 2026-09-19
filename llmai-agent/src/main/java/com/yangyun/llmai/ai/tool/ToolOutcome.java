package com.yangyun.llmai.ai.tool;

/**
 * 工具执行结果（对齐 pi agent 的 ToolResult：{@code content / isError / terminate}）。
 *
 * <p>为什么要三个字段而不是一个字符串：以前工具失败时只能把错误当正文回喂大模型，
 * 模型分不清「这是数据」还是「这是错误」，于是自由发挥 —— 2026-09-16 现场，
 * 一个不存在的域名被工具拒了，模型看到文案里有「换一个公网地址」，
 * 就真的连着换 bing、google、whois、dns.google 绕了 9 轮、烧掉 38363 prompt token。</p>
 *
 * <ul>
 *   <li>{@code text} —— 回喂给大模型的正文；</li>
 *   <li>{@code error} —— 这不是数据、是失败；失败结果一律不进 functionCall 缓存；</li>
 *   <li>{@code terminate} —— 「再试也没用」：本轮所有工具都这样时，
 *       {@code LlmChatClient} 会停止工具循环、强制收尾给用户一段可读回答。</li>
 * </ul>
 *
 * <p>约定：只有 {@link #terminal} 才会真正掐掉循环，且要求整批工具都 terminal 才生效
 * （照搬 pi 的 {@code shouldTerminateToolBatch} 规则）—— 一个工具失败不代表另一个也没用。</p>
 */
public record ToolOutcome(String text, boolean error, boolean terminate) {

    /** 成功：正文可以正常回喂，允许进缓存 */
    public static ToolOutcome ok(String text) {
        return new ToolOutcome(text == null ? "" : text, false, false);
    }

    /**
     * 成功，但本轮到此为止：结果本身是对的（可以进缓存），只是明确要求模型
     * 「把这段内容转述给用户、结束本轮」——典型是「多个同名地点请用户回编号」。
     * 与 {@link #terminal} 的区别：这不是失败。
     */
    public static ToolOutcome stop(String text) {
        return new ToolOutcome(text == null ? "" : text, false, true);
    }

    /**
     * 失败但值得再试：网络抖动、对端 5xx 这类。
     * 不掐循环，模型可以换个时间/参数再来（结果不进缓存）。
     */
    public static ToolOutcome error(String text) {
        return new ToolOutcome(text == null ? "" : text, true, false);
    }

    /**
     * 失败且**明确不该再试**：域名解析不了、被安全策略拦下、入参不合法、工具未启用。
     * 回喂文本必须自带「下一步该做什么」（通常是「把原因告诉用户 / 请用户核对信息」）。
     */
    public static ToolOutcome terminal(String text) {
        return new ToolOutcome(text == null ? "" : text, true, true);
    }

    /**
     * 归一化工具返回值：已经是 {@link ToolOutcome} 就原样用；
     * 其它（String / POJO / null）交给工厂按老规则序列化成成功结果。
     */
    public static ToolOutcome of(Object raw) {
        if (raw instanceof ToolOutcome outcome) {
            return outcome;
        }
        return null;   // 由调用方决定怎么序列化（工厂里统一处理 POJO）
    }

    /** 换错误/终止标记、保留正文 */
    public ToolOutcome withFlags(boolean error, boolean terminate) {
        return new ToolOutcome(text, error, terminate);
    }

    /** 换正文、保留错误/终止标记（工具循环里做长度截断时用） */
    public ToolOutcome withText(String newText) {
        return new ToolOutcome(newText, error, terminate);
    }

    /** 只取正文（兼容只关心字符串的老调用方与测试） */
    public String textOrEmpty() {
        return text == null ? "" : text;
    }
}
