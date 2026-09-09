package com.yangyun.llmai.bot.game;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 游戏服务单元测试（迁移点 3）：猜数字状态机 / 石头剪刀布 / 骰子 / 排行榜。
 */
@ExtendWith(MockitoExtension.class)
class GameServiceTest {

    private static final String H = "hash";

    @Mock
    private BotRedisRepository redis;
    @Mock
    private TelegramClient telegram;

    private ObjectMapper om;
    private GameService game;

    /** 固定随机源：nextInt(bound) 恒返回 forced。 */
    private Random fixedRandom(int forced) {
        return new Random() {
            @Override
            public int nextInt(int bound) {
                return forced;
            }
        };
    }

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
    }

    @Test
    @DisplayName("/guess 开局：写入会话并返回提示")
    void startGuessCreatesSession() {
        game = new GameService(redis, telegram, fixedRandom(42));

        String reply = game.guessCommand(H, 1L, "alice", "");

        assertThat(reply).contains("开局").contains("1~100");
        ArgumentCaptor<GameSession> captor = ArgumentCaptor.forClass(GameSession.class);
        verify(redis).saveGame(eq(H), eq(1L), captor.capture(), any());
        assertThat(captor.getValue().getTarget()).isEqualTo(43); // nextInt(100)=42 → +min(1)
        assertThat(captor.getValue().getType()).isEqualTo("guess");
    }

    @Test
    @DisplayName("已有会话时重复开局给出提醒")
    void startGuessRejectsWhenOngoing() {
        when(redis.findGame(H, 1L)).thenReturn(Optional.of(GameSession.newGuess(50, "alice")));
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.guessCommand(H, 1L, "alice", "");
        assertThat(reply).contains("进行中");
    }

    @Test
    @DisplayName("猜大了：提示方向并累计尝试次数")
    void guessTooHigh() {
        GameSession s = GameSession.newGuess(10, "alice");
        when(redis.findGame(H, 1L)).thenReturn(Optional.of(s));
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.guessCommand(H, 1L, "alice", "88");

        assertThat(reply).contains("太大了").contains("1 次");
        verify(redis).saveGame(eq(H), eq(1L), eq(s), any());
        assertThat(s.getAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("猜小了：提示方向")
    void guessTooLow() {
        GameSession s = GameSession.newGuess(90, "bob");
        when(redis.findGame(H, 2L)).thenReturn(Optional.of(s));
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.guessCommand(H, 2L, "bob", "3");
        assertThat(reply).contains("太小了");
    }

    @Test
    @DisplayName("猜中：删除会话、记胜场并祝贺")
    void guessCorrectWins() {
        GameSession s = GameSession.newGuess(7, "carol");
        s.setAttempts(3);
        when(redis.findGame(H, 3L)).thenReturn(Optional.of(s));
        when(redis.addWin(H, 3L, "carol")).thenReturn(5.0);
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.guessCommand(H, 3L, "carol", "7");

        assertThat(reply).contains("猜对了").contains("7").contains("胜场");
        verify(redis).deleteGame(H, 3L);
        verify(redis).addWin(H, 3L, "carol");
    }

    @Test
    @DisplayName("无会话时数字消息不被游戏消费")
    void onTextWithoutSessionIsEmpty() {
        when(redis.findGame(H, 1L)).thenReturn(Optional.empty());
        game = new GameService(redis, telegram, fixedRandom(0));

        assertThat(game.onText(H, 1L, "50")).isEmpty();
        assertThat(game.onText(H, 1L, "hello")).isEmpty();
        assertThat(game.onText(H, 1L, null)).isEmpty();
    }

    @Test
    @DisplayName("有会话时数字消息被消费并判定")
    void onTextConsumesGuess() {
        when(redis.findGame(H, 1L))
                .thenReturn(Optional.of(GameSession.newGuess(20, "dave")))
                .thenReturn(Optional.of(GameSession.newGuess(20, "dave")));
        game = new GameService(redis, telegram, fixedRandom(0));

        var high = game.onText(H, 1L, "66");
        var low = game.onText(H, 1L, "2");

        assertThat(high).isPresent().get().asString().contains("太大了");
        assertThat(low).isPresent().get().asString().contains("太小了");
    }

    @Test
    @DisplayName("RPS：石头 vs 剪刀（bot=1）→ 用户赢并记分")
    void rpsUserWins() {
        when(redis.addWin(H, 9L, "eve")).thenReturn(3.0);
        game = new GameService(redis, telegram, fixedRandom(1)); // bot 剪刀

        String reply = game.rps(H, 9L, "eve", "石头");
        assertThat(reply).contains("石头").contains("剪刀").contains("你赢了").contains("3");
        verify(redis).addWin(H, 9L, "eve");
    }

    @Test
    @DisplayName("RPS：相同手势平局不计分")
    void rpsDraw() {
        game = new GameService(redis, telegram, fixedRandom(0)); // bot 石头

        String reply = game.rps(H, 9L, "eve", "rock");
        assertThat(reply).contains("平局");
        verify(redis, never()).addWin(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @DisplayName("RPS：非法参数返回用法")
    void rpsBadArg() {
        game = new GameService(redis, telegram, fixedRandom(0));
        assertThat(game.rps(H, 1L, "u", "火球")).contains("用法");
    }

    @Test
    @DisplayName("骰子：读取 Telegram 返回点数并解读")
    void diceReadsValue() throws Exception {
        var node = om.createObjectNode();
        node.putObject("dice").put("value", 6);
        node.put("message_id", 99);
        when(telegram.sendDice("plain-token", 555L)).thenReturn(node);
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.dice("plain-token", 555L);
        assertThat(reply).contains("6 点").contains("六六大顺");
        verify(telegram).sendDice("plain-token", 555L);
    }

    @Test
    @DisplayName("/stop 结束会话")
    void stopDeletesSession() {
        when(redis.findGame(H, 4L)).thenReturn(Optional.of(GameSession.newGuess(1, "x")));
        game = new GameService(redis, telegram, fixedRandom(0));

        String reply = game.stop(H, 4L);
        assertThat(reply).contains("已结束");
        verify(redis).deleteGame(H, 4L);
    }
}
