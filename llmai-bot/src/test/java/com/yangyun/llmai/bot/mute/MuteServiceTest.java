package com.yangyun.llmai.bot.mute;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 禁言服务单元测试（迁移点 2）。
 */
@ExtendWith(MockitoExtension.class)
class MuteServiceTest {

    private static final String H = "hash-of-token";

    @Mock
    private BotRedisRepository redis;

    private MuteService muteService;

    @BeforeEach
    void setUp() {
        muteService = new MuteService(redis);
    }

    @Test
    @DisplayName("禁言应写入 Redis 且 TTL 为分钟换算的秒数")
    void muteWritesWithTtl() {
        long seconds = muteService.mute(H, 1001L, 30, "刷屏");

        assertThat(seconds).isEqualTo(30 * 60L);
        verify(redis).setMute(H, 1001L, 1800, "刷屏");
        verify(redis).setMute(H, 1001L, 1800, "刷屏");
    }

    @Test
    @DisplayName("禁言时长必须为正数")
    void muteRequiresPositiveMinutes() {
        assertThatThrownBy(() -> muteService.mute(H, 1L, 0, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("大于 0");
    }

    @Test
    @DisplayName("禁言时长超上限时收敛到 7 天")
    void muteClampsToMax() {
        long seconds = muteService.mute(H, 2L, 99999999, null);
        assertThat(seconds).isEqualTo(MuteService.MAX_MINUTES * 60);
    }

    @Test
    @DisplayName("isMuted：Redis 有禁言原因视为禁言中")
    void isMutedTrue() {
        when(redis.muteReason(H, 7L)).thenReturn("spam");
        assertThat(muteService.isMuted(H, 7L)).isTrue();
        assertThat(muteService.remainSeconds(H, 7L)).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("isMuted：无记录视为未禁言")
    void isMutedFalse() {
        when(redis.muteReason(H, 8L)).thenReturn(null);
        assertThat(muteService.isMuted(H, 8L)).isFalse();
        assertThat(muteService.remainSeconds(H, 8L)).isZero();
    }

    @Test
    @DisplayName("解封应删除禁言键，且仅对确有禁言的用户记日志")
    void unmuteDeletesKey() {
        when(redis.muteReason(H, 9L)).thenReturn(null); // 先查再删
        boolean existed = muteService.unmute(H, 9L);

        assertThat(existed).isFalse();
        verify(redis).delMute(H, 9L);
    }

    @Test
    @DisplayName("名单应过滤已过期条目")
    void listFiltersExpired() {
        when(redis.mutedUserIds(H)).thenReturn(Set.of("11", "12"));
        // 11 在禁言中；12 已过期（reason=null）
        when(redis.muteReason(H, 11L)).thenReturn("广告");
        when(redis.muteReason(eq(H), eq(12L))).thenReturn(null);
        when(redis.muteTtl(H, 11L)).thenReturn(600L);

        var list = muteService.listMutes(H);

        assertThat(list).hasSize(1);
        Map<String, Object> item = list.get(0);
        assertThat(item.get("userId")).isEqualTo(11L);
        assertThat(item.get("reason")).isEqualTo("广告");
        assertThat(item.get("remainSeconds")).isEqualTo(600L);
    }

    @Test
    @DisplayName("非法索引条目被忽略")
    void listIgnoresBadIndexEntries() {
        when(redis.mutedUserIds(H)).thenReturn(Set.of("not-a-number"));
        assertThat(muteService.listMutes(H)).isEmpty();
        verify(redis, never()).muteReason(anyString(), anyLong());
    }
}
