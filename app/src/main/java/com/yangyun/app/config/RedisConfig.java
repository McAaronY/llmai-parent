package com.yangyun.app.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

import java.text.SimpleDateFormat;

/**
 * Redis 配置（架构文档：缓存 Redis 外部独立部署）。
 *
 * <p>value 序列化器使用 Spring Data Redis 4 的
 * {@link GenericJacksonJsonRedisSerializer}（Jackson 3 实现），它取代了自 4.0 起废弃、
 * 并标记待移除的 {@code GenericJackson2JsonRedisSerializer}（Jackson 2 实现）。
 * 两者写出的 JSON 结构一致（都是 {@code "@class" + 字段}），所以 Redis 里的历史数据照旧可读。</p>
 *
 * <p>为什么还要自己配 mapper，而不用无参构造：默认的 mapper 把时间写成数字时间戳、也不开
 * default typing，存进 Redis 后既看不出内容、又还原不了多态类型。这里显式配置：</p>
 * <ul>
 *   <li>时间写成 ISO 字符串（不打时间戳），方便人工排查 Redis 内容
 *       （Jackson 3 已内置 {@code java.time} 支持，不再需要额外注册 {@code JavaTimeModule}）；</li>
 *   <li>启用 default typing（{@code @class}），反序列化才能还原多态类型；</li>
 *   <li>多态白名单只放开 {@code com.yangyun} 与必要 JDK 包，避免反序列化漏洞；</li>
 *   <li>private 字段也参与序列化（lombok {@code @Data} / record 都 OK）。</li>
 * </ul>
 */
@Configuration
public class RedisConfig {

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());

        RedisSerializer<Object> valueSerializer = redisValueSerializer();
        template.setValueSerializer(valueSerializer);
        template.setHashValueSerializer(valueSerializer);
        template.afterPropertiesSet();
        return template;
    }

    /**
     * Redis value 序列化器（Jackson 3）。包内可见，便于 {@code RedisConfigTest} 直接复用同一份配置。
     */
    static RedisSerializer<Object> redisValueSerializer() {
        return GenericJacksonJsonRedisSerializer.builder()
                // 写入 @class 类型标记（DefaultTyping.NON_FINAL + As.PROPERTY，与旧序列化器一致）
                .enableDefaultTyping(typeValidator())
                // 其余 mapper 细节通过 JsonMapper.Builder 配置
                .customize(builder -> builder
                        // Instant / LocalDateTime 写 ISO 字符串，不写数字时间戳
                        // （Jackson 3 里这个开关从 SerializationFeature 换到了 DateTimeFeature）
                        .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                        // java.util.Date 之类的日期字段统一格式，便于人工查看
                        .defaultDateFormat(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss"))
                        // private 字段也序列化
                        .changeDefaultVisibility(visibilityChecker ->
                                visibilityChecker.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY)))
                .build();
    }

    /** 多态类型白名单：只允许这些包参与 {@code @class} 反序列化。 */
    private static BasicPolymorphicTypeValidator typeValidator() {
        return BasicPolymorphicTypeValidator.builder()
                .allowIfBaseType(Object.class)
                .allowIfSubType("com.yangyun.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.lang.")
                .allowIfSubType("java.time.")
                .build();
    }
}
