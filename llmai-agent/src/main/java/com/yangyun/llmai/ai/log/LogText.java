package com.yangyun.llmai.ai.log;

/**
 * 日志文本工具：统一管理「大模型请求体 / 响应体 / 工具结果 / 记忆内容」在日志里的截断行为。
 *
 * <p>为什么要集中管：这些内容动辄几万字符，历史上代码里散落着 6 处写死的截断长度
 * （2000 / 1000 / 200 / 80 字符），排查问题最想看的 prompt 恰好被截掉了。</p>
 *
 * <p>现在由一个配置项统管：{@code llm.log.max-payload-chars}</p>
 * <table border="1">
 *   <caption>取值含义</caption>
 *   <tr><th>值</th><th>行为</th><th>适用环境</th></tr>
 *   <tr><td>{@code 0}（默认）</td><td>完全不截断，日志里就是发给大模型/大模型回带的原文</td>
 *       <td>dev（排障要求日志必须全）</td></tr>
 *   <tr><td>{@code >0}</td><td>所有调用点统一按该上限截断，并写明原文长度</td>
 *       <td>prod（建议 2000）</td></tr>
 *   <tr><td>{@code -1}</td><td>退回各调用点自己的默认上限</td><td>需要精细控制时</td></tr>
 * </table>
 *
 * <p>配置由 {@code AgentCoreConfig} 在容器启动时通过
 * {@link #configure(int)} 注入；未启动 Spring 容器（单元测试）时用默认值 0，即全量输出。</p>
 */
public final class LogText {

    /** 生效的日志截断上限：0=不截断，>0=统一上限，<0=用调用点默认值 */
    private static volatile int configuredMaxChars = 0;

    private LogText() {
    }

    /** 由配置装配（{@code llm.log.max-payload-chars}） */
    public static void configure(int maxChars) {
        configuredMaxChars = maxChars;
    }

    /** 当前生效的全局上限（供 /actuator 或日志自检使用） */
    public static int configuredMaxChars() {
        return configuredMaxChars;
    }

    /** 是否处于「日志全量」模式（不截断） */
    public static boolean isFullPayload() {
        return effectiveMax(0) <= 0;
    }

    /**
     * 按配置截断日志文本。
     *
     * @param text            原文（null 安全，返回空串）
     * @param fallbackMaxChars 仅当配置为 -1（不干预）时生效的调用点默认上限；<=0 表示不截断
     */
    public static String cut(String text, int fallbackMaxChars) {
        if (text == null) {
            return "";
        }
        int max = effectiveMax(fallbackMaxChars);
        if (max <= 0 || text.length() <= max) {
            return text;
        }
        return text.substring(0, max) + "...(日志已截断，原文 " + text.length()
                + " 字符；要全量请把 llm.log.max-payload-chars 设为 0)";
    }

    /** 不指定调用点默认值：配置为 -1 时等价于不截断 */
    public static String cut(String text) {
        return cut(text, 0);
    }

    private static int effectiveMax(int fallbackMaxChars) {
        return configuredMaxChars < 0 ? fallbackMaxChars : configuredMaxChars;
    }
}
