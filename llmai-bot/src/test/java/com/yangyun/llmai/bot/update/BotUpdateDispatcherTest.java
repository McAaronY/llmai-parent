package com.yangyun.llmai.bot.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.bot.BotRegistry;
import com.yangyun.llmai.bot.chat.PrivateChatService;
import com.yangyun.llmai.bot.game.GameService;
import com.yangyun.llmai.bot.mute.MuteService;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.UserMessageEntity;
import com.yangyun.llmai.common.db.mapper.UserMessageMapper;
import com.yangyun.llmai.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Webhook 分发器测试：禁言拦截 / 限流 / 命令 / 游戏 / 私聊 AI / 落库与 Redis 迁移。
 */
@ExtendWith(MockitoExtension.class)
class BotUpdateDispatcherTest {

    private static final String PLAIN = "123456:AAHk-token";

    @Mock
    private BotRegistry registry;
    @Mock
    private AesCipher aesCipher;
    @Mock
    private UserMessageMapper userMessageMapper;
    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private TelegramClient telegram;
    @Mock
    private BotCommandRouter commandRouter;
    @Mock
    private MuteService muteService;
    @Mock
    private PrivateChatService privateChatService;
    @Mock
    private GameService gameService;
    @Mock
    private BotRedisRepository redis;

    private ObjectMapper om;
    private BotUpdateDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        dispatcher = new BotUpdateDispatcher(registry, aesCipher, userMessageMapper, jdbcTemplate,
                telegram, commandRouter, muteService, privateChatService, gameService, redis, om);
        lenient().when(registry.contains(PLAIN)).thenReturn(true);
        lenient().when(aesCipher.encrypt(PLAIN)).thenReturn("cipher");
        lenient().when(muteService.isMuted(anyString(), anyLong())).thenReturn(false);
        lenient().when(redis.hitAndCount(anyString(), anyLong())).thenReturn(1L);
        lenient().when(redis.acquireNoticeGate(anyString(), anyLong(), any())).thenReturn(true);
        lenient().when(gameService.onText(anyString(), anyLong(), anyString())).thenReturn(Optional.empty());
        lenient().when(privateChatService.handle(anyString(), anyString(), anyLong(), anyString(),
                anyLong(), anyString())).thenReturn(false);
        lenient().when(commandRouter.handle(anyString(), anyString(), anyLong(), anyString(),
                anyLong(), anyString())).thenReturn(false);
        lenient().when(userMessageMapper.insert(any(UserMessageEntity.class))).thenReturn(1);
    }

    private JsonNode textUpdate(long userId, long chatId, String chatType, String text) throws Exception {
        String raw = """
                {"message":{"message_id":10,"from":{"id":%d,"username":"alice"},
                 "chat":{"id":%d,"type":"%s"},"text":"%s"}}
                """.formatted(userId, chatId, chatType, text).replace("\n", "");
        return om.readTree(raw);
    }

    @Test
    @DisplayName("未注册的 Bot 直接拒绝")
    void rejectsUnregisteredBot() throws Exception {
        when(registry.contains("bad")).thenReturn(false);

        Result<?> resp = dispatcher.handle("bad", textUpdate(1L, 2L, "private", "hi"));

        assertThat(resp.getCode()).isEqualTo(400);
        verify(userMessageMapper, never()).insert(any(UserMessageEntity.class));
    }

    @Test
    @DisplayName("① 禁言用户消息被拦截：提示一次、不落库、不进命令路由，并计入统计")
    void mutedUserBlocked() throws Exception {
        when(muteService.isMuted(anyString(), eq(7L))).thenReturn(true);
        when(muteService.remainSeconds(anyString(), eq(7L))).thenReturn(300L);

        Result<?> resp = dispatcher.handle(PLAIN, textUpdate(7L, 8L, "private", "在吗"));

        assertThat(resp.getCode()).isEqualTo(200);
        verify(telegram).sendMessage(eq(PLAIN), eq(8L), contains("禁言"));
        verify(redis).incrStat(anyString(), eq("muted_blocked"));
        verify(userMessageMapper, never()).insert(any(UserMessageEntity.class));
        verify(commandRouter, never()).handle(anyString(), anyString(), anyLong(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("② 超过每分钟限额的消息被静默丢弃")
    void rateLimitedDropped() throws Exception {
        when(redis.hitAndCount(anyString(), anyLong())).thenReturn(31L);

        dispatcher.handle(PLAIN, textUpdate(1L, 2L, "group", "spam"));

        verify(telegram, never()).sendMessage(anyString(), anyLong(), anyString());
        verify(userMessageMapper, never()).insert(any(UserMessageEntity.class));
        verify(redis).incrStat(anyString(), eq("rate_limited"));
    }

    @Test
    @DisplayName("③④⑤ 普通群消息：走完流水线后落库，且同步 Redis 用户缓存/最近队列/统计")
    void normalGroupMessagePersisted() throws Exception {
        Result<?> resp = dispatcher.handle(PLAIN, textUpdate(1L, 2L, "group", "大家好"));

        assertThat(resp.getCode()).isEqualTo(200);
        // Redis 迁移点断言
        verify(redis).cacheUser(anyString(), eq(1L), eq("alice"), eq(2L));
        verify(redis).pushRecent(anyString(), contains("大家好"), anyInt());
        verify(redis).incrStat(anyString(), eq("text"));
        // DB 落库
        ArgumentCaptor<UserMessageEntity> captor = ArgumentCaptor.forClass(UserMessageEntity.class);
        verify(userMessageMapper).insert(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
        assertThat(captor.getValue().getMessageType()).isEqualTo("text");
        assertThat(captor.getValue().getContent()).isEqualTo("大家好");
        assertThat(captor.getValue().getToken()).isEqualTo("cipher");
    }

    @Test
    @DisplayName("③ 命令被消费后仍落库留痕")
    void commandStillRecorded() throws Exception {
        when(commandRouter.handle(anyString(), anyString(), anyLong(), anyString(), anyLong(), eq("/help")))
                .thenReturn(true);

        dispatcher.handle(PLAIN, textUpdate(1L, 2L, "private", "/help"));

        ArgumentCaptor<UserMessageEntity> captor = ArgumentCaptor.forClass(UserMessageEntity.class);
        verify(userMessageMapper).insert(captor.capture());
        assertThat(captor.getValue().getContent()).isEqualTo("/help");
        verify(gameService, never()).onText(anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("④ 猜数字会话中的数字消息被游戏消费并发送回复")
    void gameConsumesNumericText() throws Exception {
        when(gameService.onText(anyString(), eq(5L), eq("66"))).thenReturn(Optional.of("太大了"));

        dispatcher.handle(PLAIN, textUpdate(5L, 6L, "private", "66"));

        verify(telegram).sendMessage(PLAIN, 6L, "太大了");
        verify(userMessageMapper).insert(any(UserMessageEntity.class));
    }

    @Test
    @DisplayName("⑤ 私聊文本触发 AI 管家（异步回复）且照常落库")
    void privateChatTriggersAi() throws Exception {
        when(privateChatService.handle(anyString(), anyString(), anyLong(), anyString(), anyLong(), anyString()))
                .thenReturn(true);

        dispatcher.handle(PLAIN, textUpdate(9L, 9L, "private", "帮我写首诗"));

        verify(privateChatService).handle(eq(PLAIN), anyString(), eq(9L), eq("alice"), eq(9L), eq("帮我写首诗"));
        verify(userMessageMapper).insert(any(UserMessageEntity.class));
    }

    @Test
    @DisplayName("群聊非命令消息不触发 AI（防刷屏）")
    void groupChatDoesNotTriggerAi() throws Exception {
        when(gameService.onText(anyString(), anyLong(), eq("普通闲聊"))).thenReturn(Optional.empty());

        dispatcher.handle(PLAIN, textUpdate(3L, 4L, "group", "普通闲聊"));

        verify(privateChatService, never()).handle(anyString(), anyString(), anyLong(), anyString(), anyLong(), anyString());
    }

    @Test
    @DisplayName("回调按钮：确认 + 落库 callback 记录")
    void callbackHandled() throws Exception {
        JsonNode cb = om.readTree("""
                {"callback_query":{"id":"cbq-1","data":"action:like",
                 "from":{"id":11,"username":"bob"}}}
                """);

        Result<?> resp = dispatcher.handle(PLAIN, cb);

        assertThat(resp.getCode()).isEqualTo(200);
        verify(telegram).answerCallbackQuery(PLAIN, "cbq-1", "✅ Received");
        ArgumentCaptor<UserMessageEntity> captor = ArgumentCaptor.forClass(UserMessageEntity.class);
        verify(userMessageMapper).insert(captor.capture());
        assertThat(captor.getValue().getMessageType()).isEqualTo("callback");
        assertThat(captor.getValue().getContent()).isEqualTo("action:like");
    }

    @Test
    @DisplayName("内部异常不影响固定 200 响应")
    void exceptionStillReturnsOk() throws Exception {
        when(aesCipher.encrypt(PLAIN)).thenThrow(new RuntimeException("boom"));

        Result<?> resp = dispatcher.handle(PLAIN, textUpdate(1L, 2L, "group", "hi"));
        assertThat(resp.getCode()).isEqualTo(200);
    }
}
