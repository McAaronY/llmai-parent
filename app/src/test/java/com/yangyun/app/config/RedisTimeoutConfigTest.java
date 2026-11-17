package com.yangyun.app.config;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import io.lettuce.core.ClientOptions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redis 超时配置测试：防止把超时写到 Boot 不认识的键上。
 *
 * <p>背景：{@code spring.data.redis.lettuce.timeout} / {@code lettuce.retry.*} 不是合法配置键，
 * Spring Boot 会静默忽略，回落到 Lettuce 默认建连超时 10 秒 ——
 * 表现为 Redis 不可达时请求线程被卡 10 秒，日志刷
 * {@code Cannot reconnect ... connection timed out after 10000 ms}。</p>
 */
class RedisTimeoutConfigTest {

    private static final Duration EXPECTED_TIMEOUT = Duration.ofSeconds(3);
    private static final List<String> CONFIG_FILES =
            List.of("application-dev.yml", "application-prod.yml");

    @Test
    @DisplayName("dev：spring.data.redis.timeout / connect-timeout 能绑定为 3s")
    void devTimeoutBindable() throws IOException {
        assertTimeoutBindable(loadYaml("application-dev.yml"));
    }

    @Test
    @DisplayName("prod：spring.data.redis.timeout / connect-timeout 能绑定为 3s")
    void prodTimeoutBindable() throws IOException {
        assertTimeoutBindable(loadYaml("application-prod.yml"));
    }

    @Test
    @DisplayName("不再使用 Boot 不认识的 lettuce.timeout / lettuce.retry 键")
    void noIllegalLettuceKeys() throws IOException {
        for (String file : CONFIG_FILES) {
            PropertySource<?> yaml = loadYaml(file);
            assertThat(yaml.getProperty("spring.data.redis.lettuce.timeout"))
                    .as("%s 不应出现无效键 lettuce.timeout", file).isNull();
            assertThat(yaml.getProperty("spring.data.redis.lettuce.retry.enabled"))
                    .as("%s 不应出现无效键 lettuce.retry.enabled", file).isNull();
            assertThat(yaml.getProperty("spring.data.redis.lettuce.retry.attempts"))
                    .as("%s 不应出现无效键 lettuce.retry.attempts", file).isNull();
        }
    }

    @Test
    @DisplayName("运行时：LettuceConnectionFactory 真正拿到 3s 的命令/建连超时")
    void lettuceFactoryUsesConfiguredTimeouts() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class))
                .withPropertyValues(
                        "spring.data.redis.host=localhost",
                        "spring.data.redis.timeout=3s",
                        "spring.data.redis.connect-timeout=3s")
                .run(context -> {
                    assertThat(context).hasSingleBean(LettuceConnectionFactory.class);
                    LettuceConnectionFactory factory =
                            context.getBean(LettuceConnectionFactory.class);
                    // 命令超时：决定单次 Redis 操作最多等多久（该 getter 返回毫秒）
                    assertThat(factory.getTimeout()).isEqualTo(EXPECTED_TIMEOUT.toMillis());
                    // 建连超时：决定 DNS/网络不通时多久失败
                    ClientOptions options = factory.getClientConfiguration()
                            .getClientOptions().orElseThrow();
                    assertThat(options.getSocketOptions().getConnectTimeout())
                            .isEqualTo(EXPECTED_TIMEOUT);
                });
    }

    private static void assertTimeoutBindable(PropertySource<?> yaml) {
        assertThat(bindDuration(yaml, "spring.data.redis.timeout")).isEqualTo(EXPECTED_TIMEOUT);
        assertThat(bindDuration(yaml, "spring.data.redis.connect-timeout")).isEqualTo(EXPECTED_TIMEOUT);
    }

    private static PropertySource<?> loadYaml(String fileName) throws IOException {
        List<PropertySource<?>> sources =
                new YamlPropertySourceLoader().load(fileName, new ClassPathResource(fileName));
        assertThat(sources).as("%s 应能解析为一个 PropertySource", fileName).hasSize(1);
        return sources.get(0);
    }

    private static Duration bindDuration(PropertySource<?> yaml, String key) {
        Binder binder = new Binder(ConfigurationPropertySources.from(List.of(yaml)));
        BindResult<Duration> result = binder.bind(key, Duration.class);
        assertThat(result.isBound()).as("配置键 %s 必须能被 Spring Boot 绑定", key).isTrue();
        return result.get();
    }
}