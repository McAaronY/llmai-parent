package com.yangyun.llmai.ai.mcp;

/**
 * 判定"可以忽略的 SSE 异常"。
 *
 * <p>fuyao 这类服务端只支持"一问一答"的 POST，不支持 SSE 长连接。MCP SDK 拿到
 * {@code Mcp-Session-Id} 后会额外发一个 {@code GET}（Accept: text/event-stream）去开
 * SSE 通道，服务端返回：</p>
 *
 * <pre>
 * HTTP 405
 * {"error":{"code":-32601,"message":"Route and protocol analysis failed: SSE protocol is Unsupported"}}
 * </pre>
 *
 * <p>SDK 的 SSE 解析器把 JSON 错误体当成非法 SSE 帧，抛出
 * {@code McpTransportException: Invalid SSE response. Status code: 405 Line: {...}}，
 * 最后被 {@code LifecycleInitializer} 以
 * {@code WARN Handling exception + 整条 reactor 堆栈} 打印出来。</p>
 *
 * <p>这条异常对协议本身没有任何影响（POST 握手已完成、工具可以正常调用），
 * 所以本项目统一按"只输出一行日志、然后跳过"处理。</p>
 */
final class McpSseErrors {

    /** 判定用的错误特征（大小写敏感的原文片段） */
    private static final String[] IGNORED_MARKERS = {
            "Invalid SSE response",                 // SDK 的 SSE 帧解析失败
            "SSE protocol is Unsupported",          // fuyao 明确说不支持 SSE
            "Received unrecognized SSE event type", // SSE 事件类型不认识
            "Status code: 405",                     // 405 = 方法不允许 = 不支持 GET/SSE
            "Status code:405",
    };

    private McpSseErrors() {
    }

    /**
     * 是否属于"服务端不支持 SSE 通道"引起的可忽略异常。
     *
     * <p>沿 cause 链（最多 8 层）逐个检查异常消息。</p>
     */
    static boolean isIgnorable(Throwable t) {
        Throwable cur = t;
        for (int depth = 0; depth < 8 && cur != null; depth++, cur = cur.getCause()) {
            String msg = cur.getMessage();
            if (msg == null) {
                continue;
            }
            for (String marker : IGNORED_MARKERS) {
                if (msg.contains(marker)) {
                    return true;
                }
            }
            if (cur.getCause() == cur) {
                break; // 防止自引用 cause 死循环
            }
        }
        return false;
    }

    /**
     * 单行摘要：异常类名 + message 的第一行。用于"只打一行日志"的场景。
     */
    static String summary(Throwable t) {
        if (t == null) {
            return "unknown";
        }
        String msg = firstLine(t.getMessage());
        return msg == null ? t.getClass().getSimpleName() : t.getClass().getSimpleName() + ": " + msg;
    }

    /** 取多行文本的第一行（null 安全） */
    static String firstLine(String text) {
        if (text == null) {
            return null;
        }
        int idx = text.indexOf('\n');
        return idx < 0 ? text.trim() : text.substring(0, idx).trim();
    }

    /** 沿 cause 链找到最内层的异常（便于日志里展示真正的原因） */
    static String rootCauseMessages(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        for (int depth = 0; depth < 8 && cur != null; depth++, cur = cur.getCause()) {
            String msg = firstLine(cur.getMessage());
            if (msg != null) {
                if (sb.length() > 0) {
                    sb.append(" <- ");
                }
                sb.append(msg);
            }
            if (cur.getCause() == cur) {
                break;
            }
        }
        return sb.length() == 0 ? "unknown" : sb.toString();
    }
}
