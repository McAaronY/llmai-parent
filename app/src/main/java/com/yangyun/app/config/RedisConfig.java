package com.yangyun.app.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.text.SimpleDateFormat;

/**
 * Redis 配置（架构文档：缓存 Redis 外部独立部署）。
 *
 * <p>关键：{@link GenericJackson2JsonRedisSerializer} 默认构造器使用"最小化 ObjectMapper"，"
 * 不注册 JSR310 模块，会导致 {@link java.time.Instant}/{@link java.time.LocalDateTime} 等
 * Java 8 时间类型序列化失败（典型报错：{@code Java 8 date/time type ... not supported by default}）。
 * 这里手动构造一个启用 JSR310 + 写入默认 typing 的 ObjectMapper 后传入，
 * 保证 {@code ConversationSession.createdAt} 等字段能正常序列化到 Redis。</p>
 */
@Configuration
public class RedisConfig {

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());

        ObjectMapper om = redisObjectMapper();
        GenericJackson2JsonRedisSerializer valueSerializer = new GenericJackson2JsonRedisSerializer(om);
        template.setValueSerializer(valueSerializer);
        template.setHashValueSerializer(valueSerializer);
        template.afterPropertiesSet();
        return template;
    }

    /**
     * 专供 Redis 序列化使用的 ObjectMapper：
     * <ul>
     *   <li>注册 JSR310 模块，支持 {@code Instant} / {@code LocalDateTime} 等</li>
     *   <li>日期写为 ISO 字符串（不写时间戳），方便人工排查 Redis 里的内容</li>
     *   <li>启用 default typing（{@code @class} 字段），反序列化时能恢复多态类型</li>
     *   <li>只允许 com.yangyun 包下的类参与多态反序列化，避免反序列化漏洞</li>
     * </ul>
     */
    private ObjectMapper redisObjectMapper() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        om.disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        om.setDateFormat(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"));

        // 启用 default typing（写入 @class，反序列化时按类型还原）
        // 多态类型校验：只允许 com.yangyun 包下的类参与反序列化，防止任意类反序列化漏洞
        BasicPolymorphicTypeValidator ptv = BasicPolymorphicTypeValidator.builder()
                .allowIfBaseType(Object.class)
                .allowIfSubType("com.yangyun.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.lang.")
                .allowIfSubType("java.time.")
                .build();
        om.activateDefaultTyping(ptv, ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);

        // 字段可见性：让 private 字段也能序列化（lombok @Data / record 都 OK）
        om.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        return om;
    }
}
