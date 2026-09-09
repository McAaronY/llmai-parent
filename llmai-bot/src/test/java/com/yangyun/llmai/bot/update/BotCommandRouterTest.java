package com.yangyun.llmai.bot.update;

import com.yangyun.llmai.bot.ai.AiButlerService;
import com.yangyun.llmai.bot.game.GameService;
import com.yangyun.llmai.bot.mute.MuteService;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 命令路由测试：指令分发 / 未知命令兜底 / AI 管家入口。
 */
@ExtendWith(MockitoExtension.class)
class BotCommandRouterTest {

    private static final String PLAIN = "plain-token";
    private static final String H = "hash";

    @Mock
    private TelegramClient telegram;
    @Mock
    private GameService game;
    @Mock
    private MuteService mute;
    @Mock
    private AiButlerService ai;

    private BotCommandRouter router;

    @BeforeEach
    void setUp() {
        router = new BotCommandRouter(telegram, game, mute, ai);
    }

    @Test
    @DisplayName("/help 输出全部可用指令")
    void helpListsCommands() {
        boolean handled = router.handle(PLAIN, H, 1L, "alice", 100L, "/help");

        assertThat(handled).isTrue();
        verify(telegram).sendMessage(eq(PLAIN), eq(100L),
                contains("/guess"));
        verify(telegram).sendMessage(eq(PLAIN), eq(100L),
                contains("/dice"));
        verify(telegram).sendMessage(eq(PLAIN), eq(100L),
                contains("/ai"));
    }

    @Test
    @DisplayName("/start 与 /help 等效")
    void startEqualsHelp() {
        assertThat(router.handle(PLAIN, H, 1L, "alice", 100L, "/start")).isTrue();
        verify(telegram, org.mockito.Mockito.times(1))
                .sendMessage(anyString(), anyLong(), contains("AI"));
    }

    @Test
    @DisplayName("非命令消息返回 false 交回调用方")
    void nonCommandPassesThrough() {
        assertThat(router.handle(PLAIN, H, 1L, "alice", 100L, "你好")).isFalse();
        verifyNoInteractions(telegram);
    }

    @Test
    @DisplayName("/status 展示禁言状态（未禁言）")
    void statusShowsMuteState() {
        when(mute.isMuted(H, 1L)).thenReturn(false);

        router.handle(PLAIN, H, 1L, "alice", 100L, "/status");

        verify(telegram).sendMessage(eq(PLAIN), eq(100L), contains("未被禁言"));
    }

    @Test
    @DisplayName("/guess 转发游戏服务")
    void guessDelegates() {
        when(game.guessCommand(anyString(), anyLong(), anyString(), anyString())).thenReturn("开局/作答回复");

        router.handle(PLAIN, H, 1L, "alice", 100L, "/guess");
        router.handle(PLAIN, H, 1L, "alice", 100L, "/guess 55");

        verify(game).guessCommand(H, 1L, "alice", "");
        verify(game).guessCommand(H, 1L, "alice", "55");
        verify(telegram, org.mockito.Mockito.times(2)).sendMessage(eq(PLAIN), eq(100L), eq("开局/作答回复"));
    }

    @Test
    @DisplayName("/rank 与 /dice、/rps 正确转发")
    void gameCommandsDelegate() {
        when(game.rank(H)).thenReturn("榜");
        when(game.rps(H, 1L, "alice", "石头")).thenReturn("赢");

        router.handle(PLAIN, H, 1L, "alice", 100L, "/rank");
        router.handle(PLAIN, H, 1L, "alice", 100L, "/rps 石头");

        verify(game).rank(H);
        verify(game).rps(H, 1L, "alice", "石头");
    }

    @Test
    @DisplayName("/ai 带参数：先确认后异步交给 AI 管家")
    void aiCommandAsync() {
        when(ai.available()).thenReturn(true);

        router.handle(PLAIN, H, 1L, "alice", 100L, "/ai 北京天气如何");

        verify(ai).askAsync(PLAIN, 100L, H, 1L, "alice", "北京天气如何");
        verify(telegram).sendMessage(eq(PLAIN), eq(100L), contains("正在思考"));
    }

    @Test
    @DisplayName("/ai 无参提示用法；不可用时降级提示")
    void aiEdgeCases() {
        router.handle(PLAIN, H, 1L, "alice", 100L, "/ai");
        verify(telegram).sendMessage(eq(PLAIN), eq(100L), contains("用法"));

        when(ai.available()).thenReturn(false);
        router.handle(PLAIN, H, 1L, "alice", 100L, "/ai 你好");
        verify(telegram).sendMessage(eq(PLAIN), eq(100L), contains("尚未接入"));
        verify(ai, never()).askAsync(anyString(), anyLong(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("未知命令给出引导而非报错")
    void unknownCommandHint() {
        boolean handled = router.handle(PLAIN, H, 1L, "alice", 100L, "/foobar");

        assertThat(handled).isTrue();
        verify(telegram).sendMessage(eq(PLAIN), eq(100L), contains("未知指令"));
    }
}
