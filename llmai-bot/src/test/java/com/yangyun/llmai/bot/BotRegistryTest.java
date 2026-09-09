package com.yangyun.llmai.bot;

import com.yangyun.llmai.bot.redis.BotRedisRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Bot 注册表测试（迁移点 1）：内存 L1 + Redis L2 双写与对账。
 */
@ExtendWith(MockitoExtension.class)
class BotRegistryTest {

    @Mock
    private BotRedisRepository redisRepo;

    private BotRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new BotRegistry(redisRepo);
    }

    @Test
    @DisplayName("put 双写内存与 Redis，contains 判定生效")
    void putWritesBothLayers() {
        registry.put("token-a");

        assertThat(registry.contains("token-a")).isTrue();
        assertThat(registry.size()).isEqualTo(1);
        verify(redisRepo).addActiveBot("token-a");
    }

    @Test
    @DisplayName("remove 同时清空两层")
    void removeDeletesBothLayers() {
        registry.put("token-b");
        registry.remove("token-b");

        assertThat(registry.contains("token-b")).isFalse();
        verify(redisRepo).removeActiveBot("token-b");
    }

    @Test
    @DisplayName("null token 安全忽略")
    void nullTokenIgnored() {
        registry.put(null);
        registry.remove(null);

        assertThat(registry.size()).isZero();
        verify(redisRepo, never()).addActiveBot(anyString());
    }

    @Test
    @DisplayName("对账以内存为准：清理 Redis 中已不存在的陈旧 token")
    void reconcileRemovesStaleRemoteTokens() {
        registry.put("live-token");
        when(redisRepo.activeBots()).thenReturn(Set.of("live-token", "stale-token"));

        registry.reconcileWithRedis();

        verify(redisRepo).removeActiveBot("stale-token");
        verify(redisRepo, never()).removeActiveBot("live-token");
    }
}
