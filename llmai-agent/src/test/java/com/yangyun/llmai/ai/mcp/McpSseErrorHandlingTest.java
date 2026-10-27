package com.yangyun.llmai.ai.mcp;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpTransportException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证"fuyao 不支持 SSE 通道（HTTP 405 / 非法 SSE 响应）"这类异常的处理：
 * 只输出一行日志，然后跳过，不打 SDK 的 "Handling exception" 整条堆栈。
 */
class McpSseErrorHandlingTest {

    /** fuyao 真实返回（见 logs/app.log）：405 + JSON-RPC error */
    private static final String FUYAO_405_MESSAGE =
            "Invalid SSE response. Status code: 405 Line: {\"id\":\"d80b538f-d423-4f5e-93f4-b58cdc4161e3\","
                    + "\"jsonrpc\":\"2.0\",\"error\":{\"message\":\"Route and protocol analysis failed: "
                    + "SSE protocol is Unsupported\",\"code\":-32601}}";

    // ==================== 1. 异常判定 ====================

    @Test
    void should_treat_fuyao_405_sse_error_as_ignorable() {
        assertThat(McpSseErrors.isIgnorable(new McpTransportException(FUYAO_405_MESSAGE))).isTrue();
    }

    @Test
    void should_walk_cause_chain_when_looking_for_ignorable_error() {
        Throwable wrapped = new RuntimeException("Client failed to initialize",
                new IllegalStateException(new McpTransportException(FUYAO_405_MESSAGE)));
        assertThat(McpSseErrors.isIgnorable(wrapped)).isTrue();
    }

    @Test
    void should_not_ignore_real_errors() {
        assertThat(McpSseErrors.isIgnorable(
                new McpTransportException("Bad Request. Status code:400, response-event:..."))).isFalse();
        assertThat(McpSseErrors.isIgnorable(
                new McpTransportException("Invalid request. Status code: 401"))).isFalse();
        assertThat(McpSseErrors.isIgnorable(new IllegalStateException("MCP 未连接"))).isFalse();
        assertThat(McpSseErrors.isIgnorable(new IllegalStateException())).isFalse();
        assertThat(McpSseErrors.isIgnorable(null)).isFalse();
    }

    @Test
    void summary_and_root_cause_should_be_single_line() {
        Throwable outer = new RuntimeException("外层异常", new McpTransportException(FUYAO_405_MESSAGE));

        assertThat(McpSseErrors.summary(outer)).doesNotContain("\n");
        assertThat(McpSseErrors.summary(outer)).startsWith("RuntimeException: 外层异常");

        String chain = McpSseErrors.rootCauseMessages(outer);
        assertThat(chain).doesNotContain("\n");
        assertThat(chain).contains("外层异常").contains("<-").contains("Status code: 405");

        // message 为 null 时只输出类名，不抛 NPE
        assertThat(McpSseErrors.summary(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    // ==================== 2. 传输层过滤器 ====================

    @Test
    void transport_wrapper_should_skip_ignorable_error_and_not_call_sdk_handler() {
        StubTransport stub = new StubTransport();
        SseTolerantTransport wrapper = new SseTolerantTransport("fuyao-a-share", stub);
        List<Throwable> passed = new ArrayList<>();

        wrapper.setExceptionHandler(passed::add);

        // SDK 注册进来的回调被包了一层：405 非法 SSE 响应直接跳过
        stub.fire(new McpTransportException(FUYAO_405_MESSAGE));

        assertThat(passed).isEmpty();
        assertThat(wrapper.skippedCount()).isEqualTo(1);
    }

    @Test
    void transport_wrapper_should_forward_other_errors_to_sdk_handler() {
        StubTransport stub = new StubTransport();
        SseTolerantTransport wrapper = new SseTolerantTransport("fuyao-a-share", stub);
        List<Throwable> passed = new ArrayList<>();

        wrapper.setExceptionHandler(passed::add);

        RuntimeException real = new RuntimeException("connection reset");
        stub.fire(real);

        assertThat(passed).containsExactly(real);
        assertThat(wrapper.skippedCount()).isZero();
    }

    @Test
    void transport_wrapper_should_delegate_all_other_operations() {
        StubTransport stub = new StubTransport();
        SseTolerantTransport wrapper = new SseTolerantTransport("s1", stub);

        assertThat(wrapper.protocolVersions()).containsExactly("2024-11-05");
        assertThat(wrapper.unmarshalFrom("hello", new TypeRef<String>() { })).isEqualTo("hello");
        wrapper.connect(msg -> msg).block();
        wrapper.sendMessage(null).block();
        wrapper.closeGracefully().block();

        assertThat(stub.calls).containsExactly("connect", "sendMessage", "closeGracefully");
    }

    // ==================== 3. 日志形状：一行、无堆栈 ====================

    @Test
    void skipped_error_should_log_single_line_without_stacktrace() {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger logger = ctx.getLogger(SseTolerantTransport.class.getName());
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            StubTransport stub = new StubTransport();
            SseTolerantTransport wrapper = new SseTolerantTransport("fuyao-a-share", stub);
            wrapper.setExceptionHandler(t -> {
            });
            stub.fire(new McpTransportException(FUYAO_405_MESSAGE));

            assertThat(appender.list).hasSize(1);
            ILoggingEvent event = appender.list.get(0);
            assertThat(event.getFormattedMessage()).contains("已跳过").contains("Status code: 405");
            // 关键：不带 throwable（不会打出几十行 reactor 堆栈），且整条日志只有一行
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain("\n");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    // ==================== 4. 真实连通（需 FUYAO_API_KEY） ====================

    /**
     * 连真实 fuyao，验证：
     * <ul>
     *   <li>连接与工具注册正常（SSE 被跳过不影响使用）；</li>
     *   <li>SDK 的 {@code LifecycleInitializer - Handling exception} 堆栈不再出现。</li>
     * </ul>
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "FUYAO_API_KEY", matches = ".+")
    void real_fuyao_connection_should_not_log_handling_exception() throws Exception {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger sdkLogger = ctx.getLogger("io.modelcontextprotocol.client.LifecycleInitializer");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        sdkLogger.addAppender(appender);

        ToolFactory tf = new ToolFactory(new ObjectMapper());
        McpProperties props = new McpProperties();
        props.getMcp().setApiKey(System.getenv("FUYAO_API_KEY"));
        props.getMcp().setAuthHeader("X-api-key");
        props.getMcp().setAuthPrefix("");

        McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
        cfg.setUrl("https://fuyao.aicubes.cn/mcp/a-share");
        cfg.setRequestTimeoutMs(20000);
        props.getMcpServers().put("fuyao-a-share", cfg);

        McpClientManager mgr = new McpClientManager(props, tf);
        try {
            mgr.init();
            // SSE GET 是异步发出的，等一会儿再断言
            Thread.sleep(3000);

            assertThat(mgr.activeServers()).contains("fuyao-a-share");
            assertThat(mgr.toolsOf("fuyao-a-share")).isNotEmpty();
            assertThat(appender.list)
                    .filteredOn(e -> e.getFormattedMessage().contains("Handling exception"))
                    .isEmpty();
        } finally {
            sdkLogger.detachAppender(appender);
            appender.stop();
            mgr.shutdown();
        }
    }

    // ==================== 测试桩 ====================

    /** 只记录调用、可手动触发异常回调的假传输 */
    private static final class StubTransport implements McpClientTransport {

        final List<String> calls = new ArrayList<>();
        Consumer<Throwable> handler;

        void fire(Throwable t) {
            handler.accept(t);
        }

        @Override
        public void setExceptionHandler(Consumer<Throwable> handler) {
            this.handler = handler;
        }

        @Override
        public Mono<Void> connect(Function<Mono<McpSchema.JSONRPCMessage>, Mono<McpSchema.JSONRPCMessage>> h) {
            calls.add("connect");
            return Mono.empty();
        }

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
            calls.add("sendMessage");
            return Mono.empty();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
            return (T) data;
        }

        @Override
        public List<String> protocolVersions() {
            return List.of("2024-11-05");
        }

        @Override
        public Mono<Void> closeGracefully() {
            calls.add("closeGracefully");
            return Mono.empty();
        }
    }
}
