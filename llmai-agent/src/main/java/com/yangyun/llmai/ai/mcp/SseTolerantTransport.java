package com.yangyun.llmai.ai.mcp;

import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * {@code HttpClientStreamableHttpTransport} 的薄包装层，只做一件事：
 * <b>过滤掉"服务端不支持 SSE 通道"引起的传输层异常</b>。
 *
 * <p>MCP SDK（{@code McpAsyncClient}）会把自己内部的
 * {@code LifecycleInitializer::handleException} 注册成传输层异常回调，
 * 而这个回调是无条件 {@code logger.warn("Handling exception", t)} ——
 * 于是 fuyao 返回的 405（{@code SSE protocol is Unsupported}）会打出几十行
 * reactor 堆栈，看着像出错，其实协议握手早就成功了。</p>
 *
 * <p>本包装层在 SDK 注册回调时拦一道：</p>
 * <ul>
 *   <li>{@code McpSseErrors#isIgnorable} 判定为可忽略 → 只打一行 INFO 日志然后跳过；</li>
 *   <li>其他真正的异常 → 原样交给 SDK 的处理逻辑。</li>
 * </ul>
 *
 * <p>其余方法（connect / sendMessage / close / unmarshalFrom / protocolVersions）全部直接委派。</p>
 */
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SseTolerantTransport implements McpClientTransport {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SseTolerantTransport.class);

    /** 被跳过的异常次数（便于排查与测试断言） */
    private final AtomicLong skippedCount = new AtomicLong();

    private final String serverName;
    private final McpClientTransport delegate;

    public SseTolerantTransport(String serverName, McpClientTransport delegate) {
        this.serverName = serverName;
        this.delegate = delegate;
    }

    /** 已跳过多少次非法 SSE / 405 响应 */
    public long skippedCount() {
        return skippedCount.get();
    }

    /**
     * SDK 注册异常回调的入口。这里包一层过滤器。
     */
    @Override
    public void setExceptionHandler(Consumer<Throwable> handler) {
        delegate.setExceptionHandler(t -> {
            if (McpSseErrors.isIgnorable(t)) {
                skippedCount.incrementAndGet();
                // 关键：只输出一行结果，不打堆栈
                log.info("⏭ MCP [{}] 服务端不支持 SSE 通道，已跳过（不影响工具调用）: {}",
                        serverName, McpSseErrors.rootCauseMessages(t));
                return;
            }
            handler.accept(t);
        });
    }

    @Override
    public Mono<Void> connect(
            Function<Mono<McpSchema.JSONRPCMessage>, Mono<McpSchema.JSONRPCMessage>> handler) {
        return delegate.connect(handler);
    }

    @Override
    public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
        return delegate.sendMessage(message);
    }

    @Override
    public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
        return delegate.unmarshalFrom(data, typeRef);
    }

    @Override
    public List<String> protocolVersions() {
        return delegate.protocolVersions();
    }

    @Override
    public void close() {
        delegate.close();
    }

    @Override
    public Mono<Void> closeGracefully() {
        return delegate.closeGracefully();
    }
}
