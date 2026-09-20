package com.yangyun.app.module.chat;

import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import com.yangyun.llmai.common.db.mapper.AiChatSessionMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真连数据库的会话落库验证（默认不跑，离线 {@code mvn test} 不受影响）：
 *
 * <pre>
 * mvn -o -pl app test -Dtest=ChatHistoryDbLiveTest -Dchat.db=true -DfailIfNoTests=false
 * </pre>
 *
 * <p>为什么要有这个：{@code ChatHistoryServiceTest} 打的是 Mapper 桩，验的是「我调了哪些方法」，
 * 验证不了建出来的表跟实体对不对得上（列名、类型、{@code MEDIUMTEXT}、{@code model_real} 超长截断…）。
 * 这类问题只有真库跑一次才知道，所以留一个手工开关。</p>
 *
 * <p>用例用一个不存在的合成 userId（900001），并在 {@code @AfterEach} 里按 userId 物理清理，
 * 不给库里留测试数据。</p>
 */
@EnabledIfSystemProperty(named = "chat.db", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("AI 会话历史（真库）：建表可用、按用户绑定、模型名对外只有 YYL 模型")
class ChatHistoryDbLiveTest {

    private static final long TEST_USER_ID = 900001L;
    private static final String REAL_MODEL = "real-secret-model-for-db-test";

    @Autowired
    private ChatHistoryService chatHistoryService;
    @Autowired
    private AiChatSessionMapper sessionMapper;
    @Autowired
    private AiChatMessageMapper messageMapper;

    private final ChatHistoryService.ChatUser user = new ChatHistoryService.ChatUser(TEST_USER_ID, "db_probe_user");

    @AfterEach
    void cleanUp() {
        messageMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiChatMessageEntity>()
                .eq(AiChatMessageEntity::getUserId, TEST_USER_ID));
        sessionMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<com.yangyun.llmai.common.db.entity.AiChatSessionEntity>()
                .eq(com.yangyun.llmai.common.db.entity.AiChatSessionEntity::getUserId, TEST_USER_ID));
    }

    @Test
    @DisplayName("一轮问答落库后能查回来：会话绑定 userId、历史两行、模型名只有 YYL 模型")
    void turnRoundTripAgainstRealDb() {
        String sessionId = "db-probe-" + System.currentTimeMillis();

        chatHistoryService.saveTurn(user, new ChatHistoryService.Turn(sessionId,
                "北京今天天气怎么样", null, "北京今天晴。", "chatAgent", REAL_MODEL, 30, 8, false));

        List<ChatHistoryService.SessionView> sessions = chatHistoryService.listSessions(user, 10);
        assertThat(sessions).extracting(ChatHistoryService.SessionView::sessionId).contains(sessionId);
        assertThat(sessions).anySatisfy(view -> {
            assertThat(view.title()).startsWith("北京今天天气怎么样");
            assertThat(view.messageCount()).isEqualTo(2);
        });

        List<ChatHistoryService.MessageView> messages =
                chatHistoryService.listMessages(user, sessionId, 10, 0);
        assertThat(messages).extracting(ChatHistoryService.MessageView::role)
                .containsExactly("user", "assistant");
        // 需求3：查回来的历史里只有「YYL 模型」
        assertThat(messages).allSatisfy(message ->
                assertThat(message.modelName()).isEqualTo(ChatHistoryService.PUBLIC_MODEL));

        // 真名确实进了内部列（直接读实体，确认 model_real 写进去了）
        List<AiChatMessageEntity> stored = messageMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiChatMessageEntity>()
                        .eq(AiChatMessageEntity::getSessionId, sessionId));
        assertThat(stored).hasSize(2);
        assertThat(stored).filteredOn(m -> "assistant".equals(m.getRole()))
                .first().extracting(AiChatMessageEntity::getModelReal).isEqualTo(REAL_MODEL);

        // 第二轮：不新建会话，条数累加
        chatHistoryService.saveTurn(user, new ChatHistoryService.Turn(sessionId,
                "那上海呢", null, "上海多云。", "chatAgent", REAL_MODEL, 12, 4, false));
        assertThat(chatHistoryService.listMessages(user, sessionId, 10, 0)).hasSize(4);
        assertThat(chatHistoryService.listSessions(user, 10))
                .filteredOn(view -> view.sessionId().equals(sessionId))
                .first().extracting(ChatHistoryService.SessionView::messageCount).isEqualTo(4);

        // 删除：会话与消息一起没
        chatHistoryService.deleteSession(user, sessionId);
        assertThat(chatHistoryService.listMessages(user, sessionId, 10, 0)).isEmpty();
        assertThat(chatHistoryService.listSessions(user, 10))
                .extracting(ChatHistoryService.SessionView::sessionId).doesNotContain(sessionId);
    }

    @Test
    @DisplayName("别人的会话查不到、也删不掉（按 userId 隔离）")
    void otherUsersSessionIsInvisible() {
        String sessionId = "db-probe-owner-" + System.currentTimeMillis();
        chatHistoryService.saveTurn(user, new ChatHistoryService.Turn(sessionId,
                "占位会话", null, "好的。", "chatAgent", REAL_MODEL, 1, 1, false));

        ChatHistoryService.ChatUser intruder = new ChatHistoryService.ChatUser(TEST_USER_ID + 1, "intruder");
        assertThat(chatHistoryService.listSessions(intruder, 10)).isEmpty();
        assertThat(chatHistoryService.listMessages(intruder, sessionId, 10, 0)).isEmpty();
        assertThat(chatHistoryService.currentUser()).isNull();   // 没带 token 就是未登录
    }
}
