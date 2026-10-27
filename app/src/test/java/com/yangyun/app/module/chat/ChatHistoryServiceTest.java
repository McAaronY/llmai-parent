package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.entity.AiChatSessionEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import com.yangyun.llmai.common.db.mapper.AiChatSessionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 会话历史落库的核心行为测试（三条需求各一条主线）：
 * <ol>
 *   <li>登录用户 → 会话绑定 userId 并落库（session + user/assistant 两条消息）；</li>
 *   <li>未登录 → 一次库都不碰；</li>
 *   <li>模型名 → 库里 model_name 恒为「YYL 模型」，真名只进 model_real，读接口视图根本没有这一列。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AI 会话历史：登录绑定用户、未登录不落库、模型名对外统一 YYL 模型")
class ChatHistoryServiceTest {

    @Mock
    private AiChatSessionMapper sessionMapper;
    @Mock
    private AiChatMessageMapper messageMapper;
    @Mock
    private AsyncChatHistoryService asyncHistoryService;

    private ChatHistoryService service;

    private static final ChatHistoryService.ChatUser USER =
            new ChatHistoryService.ChatUser(7L, "xiaoyang");
    private static final String REAL_MODEL = "real-secret-model-9000";

    private ChatHistoryService service() {
        service = new ChatHistoryService(sessionMapper, messageMapper, asyncHistoryService);
        return service;
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ==================== 需求2：未登录不落库 ====================

    @Test
    @DisplayName("未登录（无 JWT）：currentUser 返回 null，saveTurn 完全不碰数据库")
    void anonymousSkipsPersistence() {
        ChatHistoryService svc = service();
        assertThat(svc.currentUser()).isNull();

        svc.saveTurn(null, turn("sess-a", "北京天气", "晴"));

        verifyNoInteractions(sessionMapper, messageMapper);
    }

    @Test
    @DisplayName("token 里没有可用 user_id：同样算未登录，不落库")
    void tokenWithoutUserIdIsAnonymous() {
        SecurityContextHolder.getContext().setAuthentication(
                jwtAuth(jwt(Map.of("username", "ghost"), "subject-not-number")));

        assertThat(service().currentUser()).isNull();
    }

    // ==================== 需求1：登录用户绑定 + 落库 ====================

    @Test
    @DisplayName("登录用户：currentUser 从 JWT 的 user_id / username 取值")
    void currentUserFromJwt() {
        SecurityContextHolder.getContext().setAuthentication(
                jwtAuth(jwt(Map.of("user_id", 7, "username", "xiaoyang"), "7")));

        ChatHistoryService.ChatUser user = service().currentUser();

        assertThat(user).isNotNull();
        assertThat(user.userId()).isEqualTo(7L);
        assertThat(user.username()).isEqualTo("xiaoyang");
    }

    @Test
    @DisplayName("首轮提问：会话按 userId 绑定入库，并写入 user + assistant 两条消息")
    void firstTurnCreatesSessionAndTwoMessages() {
        when(sessionMapper.selectOne(any())).thenReturn(null);
        ChatHistoryService svc = service();

        svc.saveTurn(USER, turn("sess-1", "北京今天天气怎么样", "北京今天晴。"));

        ArgumentCaptor<AiChatSessionEntity> sessionCap =
                ArgumentCaptor.forClass(AiChatSessionEntity.class);
        verify(sessionMapper).insert(sessionCap.capture());
        assertThat(sessionCap.getValue().getUserId()).isEqualTo(7L);
        assertThat(sessionCap.getValue().getUsername()).isEqualTo("xiaoyang");
        assertThat(sessionCap.getValue().getSessionId()).isEqualTo("sess-1");
        assertThat(sessionCap.getValue().getTitle()).startsWith("北京今天天气怎么样");
        assertThat(sessionCap.getValue().getMessageCount()).isEqualTo(2);

        ArgumentCaptor<AiChatMessageEntity> messageCap = ArgumentCaptor.forClass(AiChatMessageEntity.class);
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(messageCap.capture());
        assertThat(messageCap.getAllValues()).extracting(AiChatMessageEntity::getRole)
                .containsExactly("user", "assistant");
        assertThat(messageCap.getAllValues()).allSatisfy(message -> {
            assertThat(message.getUserId()).isEqualTo(7L);
            assertThat(message.getSessionId()).isEqualTo("sess-1");
        });
        assertThat(messageCap.getAllValues().get(1).getContent()).isEqualTo("北京今天晴。");
    }

    @Test
    @DisplayName("同一会话的第二轮：不再新建会话，只累加条数并补两条消息")
    void secondTurnUpdatesExistingSession() {
        when(sessionMapper.selectOne(any())).thenReturn(existingSession("sess-1"));
        ChatHistoryService svc = service();

        svc.saveTurn(USER, turn("sess-1", "那上海呢", "上海多云。"));

        verify(sessionMapper, never()).insert(any(AiChatSessionEntity.class));
        verify(sessionMapper).update(isNull(), any());
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(any(AiChatMessageEntity.class));
    }

    @Test
    @DisplayName("工具回喂（resume）：只补一条 assistant 消息，不新增用户消息")
    void resumeAppendsAssistantOnly() {
        when(sessionMapper.selectOne(any())).thenReturn(existingSession("sess-1"));
        ChatHistoryService svc = service();
        AiConversationService.ConversationAnswer answer = new AiConversationService.ConversationAnswer(
                List.of(), "已经帮你复制好了。", ChatHistoryService.PUBLIC_MODEL,
                new TokenUsage(40, 6, 46, 0), List.of(), List.of(), null, "sess-1", REAL_MODEL);

        svc.saveResume(USER, "sess-1", answer);

        ArgumentCaptor<AiChatMessageEntity> cap = ArgumentCaptor.forClass(AiChatMessageEntity.class);
        verify(messageMapper).insert(cap.capture());
        assertThat(cap.getValue().getRole()).isEqualTo("assistant");
        assertThat(cap.getValue().getContent()).isEqualTo("已经帮你复制好了。");
        assertThat(cap.getValue().getPromptTokens()).isEqualTo(40);
    }

    @Test
    @DisplayName("不带 sessionId：登录用户落到自己的 user-<id>-default，未登录交给会话服务默认值")
    void sessionIdResolution() {
        ChatHistoryService svc = service();

        assertThat(svc.resolveSessionId(USER, null)).isEqualTo("user-7-default");
        assertThat(svc.resolveSessionId(USER, "  ")).isEqualTo("user-7-default");
        assertThat(svc.resolveSessionId(USER, " sess-9 ")).isEqualTo("sess-9");
        assertThat(svc.resolveSessionId(null, null)).isNull();
    }

    @Test
    @DisplayName("会话属于别的用户：checkOwnership 拒绝（防甲拿乙的 sessionId 串会话）")
    void ownershipIsEnforced() {
        AiChatSessionEntity other = existingSession("sess-1");
        other.setUserId(99L);
        when(sessionMapper.selectOne(any())).thenReturn(other);
        ChatHistoryService svc = service();

        assertThatThrownBy(() -> svc.checkOwnership(USER, "sess-1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("会话不存在或不属于当前用户");
    }

    @Test
    @DisplayName("自己的会话 / 还没入库的 sessionId：checkOwnership 放过")
    void ownershipAllowsOwnAndUnknownSessions() {
        when(sessionMapper.selectOne(any())).thenReturn(existingSession("sess-1"));
        ChatHistoryService svc = service();

        assertThatCode(() -> svc.checkOwnership(USER, "sess-1")).doesNotThrowAnyException();
        assertThatCode(() -> svc.checkOwnership(USER, null)).doesNotThrowAnyException();
        assertThatCode(() -> svc.checkOwnership(null, "sess-1")).doesNotThrowAnyException();
    }

    // ==================== 需求3：模型名对外统一 ====================

    @Test
    @DisplayName("落库两列：model_name=YYL 模型，真名只进 model_real")
    void realModelGoesToInternalColumnOnly() {
        when(sessionMapper.selectOne(any())).thenReturn(null);
        ChatHistoryService svc = service();

        svc.saveTurn(USER, turn("sess-1", "你是谁", "我是 YYL 模型。"));

        ArgumentCaptor<AiChatMessageEntity> cap = ArgumentCaptor.forClass(AiChatMessageEntity.class);
        verify(messageMapper, org.mockito.Mockito.times(2)).insert(cap.capture());
        assertThat(cap.getAllValues()).allSatisfy(message ->
                assertThat(message.getModelName()).isEqualTo("YYL 模型"));
        assertThat(cap.getAllValues().get(1).getModelReal()).isEqualTo(REAL_MODEL);
    }

    @Test
    @DisplayName("历史视图根本没有 model_real 字段，真名没有出口")
    void messageViewHasNoRealModelField() {
        assertThat(java.util.Arrays.stream(ChatHistoryService.MessageView.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName))
                .contains("modelName")
                .doesNotContain("modelReal");

        AiChatMessageEntity stored = new AiChatMessageEntity();
        stored.setId(1L);
        stored.setSessionId("sess-1");
        stored.setRole("assistant");
        stored.setContent("我是 YYL 模型。");
        stored.setModelName("YYL 模型");
        stored.setModelReal(REAL_MODEL);
        stored.setCreatedAt(new Date());

        ChatHistoryService.MessageView view = ChatHistoryService.MessageView.from(stored);
        assertThat(view.modelName()).isEqualTo("YYL 模型");
    }

    // ==================== 兜底：库坏了也不能影响对话 ====================

    @Test
    @DisplayName("写库抛异常：saveTurn 只记日志，不把异常抛给对话链路")
    void persistenceFailureDoesNotBreakChat() {
        when(sessionMapper.selectOne(any())).thenThrow(new IllegalStateException("db down"));
        ChatHistoryService svc = service();

        assertThatCode(() -> svc.saveTurn(USER, turn("sess-1", "你好", "你好，有什么可以帮你？")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("消息写入抛异常：不影响对话，也不向上抛")
    void messageWriteFailureDoesNotBreakChat() {
        when(sessionMapper.selectOne(any())).thenReturn(existingSession("sess-1"));
        when(messageMapper.insert(any(AiChatMessageEntity.class)))
                .thenThrow(new IllegalStateException("db gone"));

        assertThatCode(() -> service().saveTurn(USER, turn("sess-1", "你好", "你好。")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("删除别人的会话：返回 404（不区分「不存在」与「别人的」）")
    void deleteUnknownSessionReturns404() {
        when(sessionMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service().deleteSession(USER, "sess-x"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("会话不存在");
    }

    // ==================== 辅助 ====================

    private static ChatHistoryService.Turn turn(String sessionId, String userText, String assistantText) {
        return new ChatHistoryService.Turn(sessionId, userText, null, assistantText,
                "chatAgent", REAL_MODEL, 30, 8, false);
    }

    private static AiChatSessionEntity existingSession(String sessionId) {
        AiChatSessionEntity entity = new AiChatSessionEntity();
        entity.setId(1L);
        entity.setSessionId(sessionId);
        entity.setUserId(USER.userId());
        entity.setUsername(USER.username());
        entity.setTitle("北京今天天气怎么样");
        entity.setMessageCount(2);
        entity.setPromptTokens(30);
        entity.setCompletionTokens(8);
        entity.setCreatedAt(new Date());
        entity.setUpdatedAt(new Date());
        return entity;
    }

    private static Jwt jwt(Map<String, Object> claims, String subject) {
        Instant now = Instant.now();
        return new Jwt("raw-token-value", now, now.plusSeconds(600),
                Map.of("alg", "HS256"), claims.isEmpty() ? Map.of("sub", subject) : withSub(claims, subject));
    }

    /** 造一个「已登录」的认证对象（与资源服务器 JwtAuthenticationConverter 产出的一致）。 */
    private static JwtAuthenticationToken jwtAuth(Jwt jwt) {
        return new JwtAuthenticationToken(jwt,
                org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    private static Map<String, Object> withSub(Map<String, Object> claims, String subject) {
        java.util.Map<String, Object> merged = new java.util.HashMap<>(claims);
        merged.put("sub", subject);
        return merged;
    }
}
