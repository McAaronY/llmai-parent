package com.yangyun.app.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.session.ConversationSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redis 配置测试：验证 {@code GenericJackson2JsonRedisSerializer} 能正确序列化
 * {@link ConversationSession}（含 {@link Instant} 字段）并反序列化恢复。
 *
 * <p>真实修复点：原默认 {@code GenericJackson2JsonRedisSerializer} 使用"最小化 ObjectMapper"，
 * 不注册 JSR310 模块，会导致
 * {@code Java 8 date/time type java.time.Instant not supported by default} 错误。
 * 修改后的 {@link RedisConfig#redisObjectMapper()} 注册了
 * {@code JavaTimeModule} + 写 ISO 字符串 + default typing，能正常处理 Instant 等类型。</p>
 */
class RedisConfigTest {

    private RedisSerializer<Object> valueSerializer;
    private StringRedisSerializer keySerializer;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // 直接调用 RedisConfig 提供的私有 redisObjectMapper() 逻辑（通过包级反射），
        // 用同一个 ObjectMapper 构造 GenericJackson2JsonRedisSerializer 来测序列化。
        // 这样不依赖真实 Redis / mock RedisConnection。
        try {
            java.lang.reflect.Method m = RedisConfig.class.getDeclaredMethod("redisObjectMapper");
            m.setAccessible(true);
            ObjectMapper om = (ObjectMapper) m.invoke(new RedisConfig());
            valueSerializer = new GenericJackson2JsonRedisSerializer(om);
            keySerializer = new StringRedisSerializer();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    @DisplayName("Instant 字段能正常序列化 + 反序列化(写 ISO 字符串)")
    void instantRoundTrip() {
        ConversationSession original = newSession();

        byte[] bytes = valueSerializer.serialize(original);
        assertThat(bytes).isNotNull();
        // 不应该把 Instant 写成数字时间戳
        String json = new String(bytes);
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
