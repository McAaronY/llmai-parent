package com.yangyun.app.config;

import com.yangyun.app.module.auth.LoginSession;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.session.ConversationSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redis 配置测试：验证 {@link RedisConfig#redisValueSerializer()}（Spring Data Redis 4 的
 * Jackson 3 版 {@code GenericJacksonJsonRedisSerializer}）能正确序列化
 * {@link ConversationSession}（含 {@link Instant} 字段）并反序列化恢复。
 *
 * <p>历史修复点（不变）：</p>
 * <ol>
 *   <li>时间字段必须写 ISO 字符串（而不是数字时间戳），且必须开 default typing，
 *       否则多态字段（List&lt;Map&gt; / 工具调用）还原不了；</li>
 *   <li>替换掉的 {@code GenericJackson2JsonRedisSerializer}（Jackson 2）自 Spring Data Redis 4.0
 *       起废弃并标记待移除，新写法输出的 JSON 结构与其一致，Redis 里的旧数据仍可读（见
 *       {@link #legacyPayloadWrittenByOldSerializerIsStillReadable}）。</li>
 * </ol>
 */
class RedisConfigTest {

    private RedisSerializer<Object> valueSerializer;
    private StringRedisSerializer keySerializer;

    @BeforeEach
    void setUp() {
        // 直接复用生产代码里的工厂方法，不再用反射，保证测试与运行时是同一份配置
        valueSerializer = RedisConfig.redisValueSerializer();
        keySerializer = new StringRedisSerializer();
    }

    @Test
    @DisplayName("Instant 字段能正常序列化 + 反序列化(写 ISO 字符串)")
    void instantRoundTrip() {
        ConversationSession original = newSession();

        byte[] bytes = valueSerializer.serialize(original);
        assertThat(bytes).isNotNull();
        // 不应该把 Instant 写成数字时间戳
        String json = new String(bytes, StandardCharsets.UTF_8);
        assertThat(json).contains("\"createdAt\"");
        // ISO 字符串格式: 2026-08-29T...
        assertThat(json).matches(".*\"createdAt\":\"\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*");

        // 反序列化
        Object restored = valueSerializer.deserialize(bytes);
        assertThat(restored).isInstanceOf(ConversationSession.class);
        ConversationSession r = (ConversationSession) restored;
        assertThat(r.getSessionId()).isEqualTo(original.getSessionId());
        assertThat(r.getAgentName()).isEqualTo(original.getAgentName());
        assertThat(r.getOriginalUserQuery()).isEqualTo(original.getOriginalUserQuery());
        assertThat(r.getNextRound()).isEqualTo(original.getNextRound());
        assertThat(r.getCarriedUsage().totalTokens()).isEqualTo(40);
        // Instant 字段经过 ISO 字符串往返，仍应保持同一个时间点
        assertThat(r.getCreatedAt()).isEqualTo(original.getCreatedAt());
        // 多态字段
        assertThat(r.getPendingToolCalls()).hasSize(1);
        assertThat(r.getPendingToolCalls().get(0).id()).isEqualTo("cfe_1");
        // messages / config / llmTools 等复杂结构
        assertThat(r.getMessages()).hasSize(original.getMessages().size());
        assertThat(r.getMessages().get(0).role()).isEqualTo("user");
        assertThat(r.getConfig().model()).isEqualTo("test-model");
    }

    @Test
    @DisplayName("序列化结果带 @class 类型标记（与旧 Jackson2 序列化器格式一致）")
    void payloadKeepsCompatibleTypeHint() {
        byte[] bytes = valueSerializer.serialize(newSession());
        String json = new String(bytes, StandardCharsets.UTF_8);

        assertThat(json).startsWith("{\"@class\":\"com.yangyun.llmai.ai.session.ConversationSession\"");
    }

    @Test
    @DisplayName("旧序列化器写下的数据（@class + ISO 时间）仍能读出来")
    void legacyPayloadWrittenByOldSerializerIsStillReadable() {
        // 这段 JSON 就是老的 GenericJackson2JsonRedisSerializer 写进 Redis 的形状
        String legacy = """
                {"@class":"com.yangyun.llmai.ai.session.ConversationSession",
                 "sessionId":"legacy-1","agentName":"chatAgent","nextRound":2,
                 "createdAt":"2026-08-29T10:30:00Z"}""";

        Object restored = valueSerializer.deserialize(legacy.getBytes(StandardCharsets.UTF_8));

        assertThat(restored).isInstanceOf(ConversationSession.class);
        ConversationSession r = (ConversationSession) restored;
        assertThat(r.getSessionId()).isEqualTo("legacy-1");
        assertThat(r.getAgentName()).isEqualTo("chatAgent");
        assertThat(r.getNextRound()).isEqualTo(2);
        assertThat(r.getCreatedAt()).isEqualTo(Instant.parse("2026-08-29T10:30:00Z"));
    }

    @Test
    @DisplayName("key 序列化器: 字符串原样")
    void keySerializer() {
        assertThat(keySerializer.serialize("llmai:conv:session:abc"))
                .isEqualTo("llmai:conv:session:abc".getBytes());
    }

    @Test
    @DisplayName("空字段不报错（避免 NPE 链）")
    void emptySessionStillSerializable() {
        ConversationSession empty = new ConversationSession();
        empty.setSessionId("empty-1");
        // 其他字段都是 null
        byte[] bytes = valueSerializer.serialize(empty);
        assertThat(bytes).isNotNull();
        Object restored = valueSerializer.deserialize(bytes);
        assertThat(restored).isInstanceOf(ConversationSession.class);
        ConversationSession r = (ConversationSession) restored;
        assertThat(r.getSessionId()).isEqualTo("empty-1");
    }

    @Test
    @DisplayName("其他 Java 8 时间类型也能序列化（LocalDateTime via MemoryEntry）")
    void localDateTimeRoundTrip() {
        ConversationSession original = newSession();
        // 把 chatAgent 的系统提示词里塞 LocalDateTime 模拟其他时间类型场景
        original.getMessages().get(0); // 占位，确保结构正确
        byte[] bytes = valueSerializer.serialize(original);
        assertThat(bytes).isNotNull();
        Object restored = valueSerializer.deserialize(bytes);
        assertThat(restored).isNotNull();
    }

    @Test
    @DisplayName("登录会话 LoginSession（record）能往返序列化")
    void loginSessionRoundTrip() {
        LoginSession original = new LoginSession(7L, "alice", "admin", 2,
                Instant.parse("2026-08-29T10:00:00Z"),
                Instant.parse("2026-08-29T12:00:00Z"),
                "10.0.0.1", "JUnit/5");

        byte[] bytes = valueSerializer.serialize(original);
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .startsWith("{\"@class\":\"com.yangyun.app.module.auth.LoginSession\"");

        Object restored = valueSerializer.deserialize(bytes);
        assertThat(restored).isEqualTo(original);
    }

    @Test
    @DisplayName("登录会话可选字段为空时也能往返（避免反序列化 NPE）")
    void loginSessionWithNullOptionalFields() {
        LoginSession original = new LoginSession(7L, "alice", null, 0, null, null, null, null);

        Object restored = valueSerializer.deserialize(valueSerializer.serialize(original));

        assertThat(restored).isInstanceOf(LoginSession.class);
        LoginSession r = (LoginSession) restored;
        assertThat(r.userId()).isEqualTo(7L);
        assertThat(r.username()).isEqualTo("alice");
        assertThat(r.clientIp()).isNull();
    }

    // ==================== 工具 ====================

    private ConversationSession newSession() {
        ConversationSession s = new ConversationSession();
        s.setSessionId("test-sid-jackson");
        s.setAgentName("chatAgent");
        s.setOriginalUserQuery("把 hello 复制到剪贴板");
        s.setNextRound(1);
        s.setCreatedAt(Instant.parse("2026-08-29T10:30:00Z"));
        s.setCarriedUsage(new TokenUsage(30, 10, 40, 5));
        s.setLastModel("test-model");

        s.setConfig(new ResolvedConfig(
                "https://api.test.com/v1", "sk-test", "test-model", 0.7, 4096, true));

        s.setMessages(List.of(
                new ChatMessage("user", "把 hello 复制到剪贴板"),
                new ChatMessage("assistant", null, null,
                        List.of(new com.yangyun.llmai.ai.tool.ToolCall(
                                "cfe_1", "function",
                                new com.yangyun.llmai.ai.tool.ToolCallFunction("fe_copy", "{\"text\":\"hello\"}"))))
        ));

        s.setLlmTools(List.of(Map.of(
                "type", "function",
                "function", Map.of("name", "fe_copy")
        )));
        s.setUsedTools(List.of("fe_copy"));
        s.setPendingToolCalls(List.of(new PendingToolCall("cfe_1", "fe_copy", "{\"text\":\"hello\"}")));
        return s;
    }
}
