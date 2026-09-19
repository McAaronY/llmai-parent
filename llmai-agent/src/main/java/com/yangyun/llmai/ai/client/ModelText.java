package com.yangyun.llmai.ai.client;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;

import java.util.regex.Pattern;

/**
 * 大模型回复的统一取值与清洗：正文兜底、去掉结束/思考标记、抠出 JSON。
 *
 * <p>为什么单独一个类，而不是各调用点自己 {@code message.content().toString()}：</p>
 * <ol>
 *   <li><b>答案可能整个写在 {@code reasoning_content} 里</b>。带思考的供应商会把 {@code content} 留空
 *       （2026-09-15 天气事故、2026-09-16 意图识别事故都是这个形状），
 *       只认 {@code content} 就会被误判成「模型没回答」；</li>
 *   <li><b>正文里会混进 {@code </s>}、{@code 
}、{@code <|end|>} 这类控制 token</b>
 *       （网关没剥），带着它们解析 JSON 必挂；</li>
 *   <li><b>旧实现用「第一个 [ 到最后一个 ]」抠 JSON</b>，模型回「解释 + 数组 + 解释」或「两个数组」时
 *       会把中间的文字/控制 token 一起圈进来 → 解析失败。改成括号平衡扫描，取第一个完整结构。</li>
 * </ol>
 */
public final class ModelText {

    /** 结束符 / 思考段标记：模型偶尔把它们当正文吐回来，解析前一律去掉 */
    private static final Pattern CONTROL_TOKENS = Pattern.compile(
            "</?s>|<\\|[^|>]{0,24}\\|>|</?thinking>|</?think>|<\\|[a-z_]*begin\\|>",
            Pattern.CASE_INSENSITIVE);

    private ModelText() {
    }

    /** 取第一条 choice 的正文：content 为空时退回 reasoning_content，都没有就是空串 */
    public static String content(ChatResponse resp) {
        if (resp == null || resp.choices() == null || resp.choices().isEmpty()) {
            return "";
        }
        ChatMessage msg = resp.choices().getFirst().message();
        if (msg == null) {
            return "";
        }
        String main = text(msg.content());
        if (!main.isBlank()) {
            return clean(main);
        }
        String reasoning = msg.reasoningContent();
        return reasoning == null ? "" : clean(reasoning);
    }

    /** 去掉控制 token 与首尾空白 */
    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        return CONTROL_TOKENS.matcher(text).replaceAll("").trim();
    }

    /**
     * 从回复文本里抠出 JSON（容忍 ```json 围栏、前后解释文字）。
     *
     * <p>找不到成对的 {} / [] 时返回清洗后的原文，交给调用方决定怎么报错，
     * 保持与旧 {@code LlmRequestExecutor.extractJson} 的兼容行为。</p>
     */
    public static String extractJson(String content) {
        String text = clean(content == null ? "" : content);
        if (text.isBlank()) {
            return "{}";
        }
        int fence = text.indexOf("```");
        if (fence >= 0) {
            int start = text.indexOf('\n', fence);
            int end = text.lastIndexOf("```");
            if (start > 0 && end > start) {
                text = text.substring(start + 1, end).trim();
            }
        }
        int begin = firstJsonStart(text);
        if (begin < 0) {
            return text;
        }
        int end = matchBalance(text, begin);
        return end > begin ? text.substring(begin, end + 1) : text.substring(begin);
    }

    /** 第一个 { 或 [ 的位置（跳过字符串字面量里的括号） */
    private static int firstJsonStart(String text) {
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (!inString && (c == '{' || c == '[')) {
                return i;
            }
        }
        return -1;
    }

    /** 从 open 处做括号平衡扫描，返回与之配对的闭合下标；没闭合返回 -1 */
    private static int matchBalance(String text, int open) {
        char openChar = text.charAt(open);
        char closeChar = openChar == '{' ? '}' : ']';
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (c == openChar) {
                depth++;
            } else if (c == closeChar) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            } else if (c == '{' || c == '[') {
                // 另一种开括号也要计深度，否则 {"a":[1]} 会被提前截断
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** content 可能是 String，也可能是多模态片段列表：只取 text 片段拼起来 */
    private static String text(Object content) {
        if (content == null) {
            return "";
        }
        if (content instanceof String s) {
            return s;
        }
        if (content instanceof java.util.List<?> parts) {
            StringBuilder sb = new StringBuilder();
            for (Object part : parts) {
                if (part instanceof com.yangyun.llmai.ai.client.model.ContentPart cp
                        && cp.text() != null) {
                    sb.append(cp.text());
                } else if (part != null && !(part instanceof com.yangyun.llmai.ai.client.model.ContentPart)) {
                    sb.append(part);
                }
            }
            return sb.toString();
        }
        return String.valueOf(content);
    }
}
