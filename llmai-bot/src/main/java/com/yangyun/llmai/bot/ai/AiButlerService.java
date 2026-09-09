package com.yangyun.llmai.bot.ai;

import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * AI 管家（迁移点 4）：把 llmai-agent 的「意图路由 + Agent 对话 + 工具调用」
 * 能力桥接给 Telegram Bot。
 *
 * <p>关键设计：
 * <ul>
 *   <li>通过 {@link ObjectProvider} 弱依赖 AiConversationService——agent 模块缺席时优雅降级；</li>
 *   <li>独立线程池异步回复，保证 Webhook 快速返回 200（Telegram 要求）；</li>
 *   <li>回复前先发 sendChatAction(typing) 提升体验。</li>
 * </ul></p>
 */
@Slf4j
@Service
public class AiButlerService {

    private final ObjectProvider<AiConversationService> conversationProvider;
    private final TelegramClient telegram;
    private final ThreadPoolExecutor executor;

    public AiButlerService(ObjectProvider<AiConversationService> conversationProvider,
                           TelegramClient telegram) {
        this.conversationProvider = conversationProvider;
        this.telegram = telegram;
        this.executor = new ThreadPoolExecutor(
                2, 4, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(200),
                r -> {
                    Thread t = new Thread(r, "bot-ai-butler-" + r.hashCode());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    /** AI 管家是否可用（classpath 与容器中是否存在 AiConversationService）。 */
    public boolean available() {
        return conversationProvider.getIfAvailable() != null;
    }

    /** 同步问答：供测试与未来工具化调用使用。 */
    public String askSync(String sessionKey, String question) {
        AiConversationService svc = conversationProvider.getIfAvailable();
        if (svc == null) {
            log.warn("[AI管家] 未接入 llmai-agent，降级返回提示 session={}", sessionKey);
            return "🤖 AI 管家尚未接入，请联系管理员启用（需部署 llmai-agent 模块）。";
        }
        long start = System.currentTimeMillis();
        log.info("[AI管家] 收到提问 session={} q={}", sessionKey, Tokens.tail(question, 120));
        try {
            AiConversationService.ConversationAnswer ans = svc.ask(question);
            String answer = ans.answer();
            log.info("[AI管家] 回复完成 session={} 耗时={}ms 回复长度={}",
                    sessionKey, System.currentTimeMillis() - start, answer.length());
            return answer;
        } catch (Exception e) {
            log.error("[AI管家] 调用失败 session={} q={}", sessionKey, Tokens.tail(question, 120), e);
            return "🤖 AI 管家开小差了，请稍后再试～";
        }
    }

    /**
     * 异步问答并直接推送给用户：先 typing 提示 → 调用 Agent → sendMessage 回复。
     *
     * @param plainToken 明文 bot token
     * @param chatId     回复目标会话
     * @param h          token 的 sha256（用于会话 key 隔离）
     */
    public void askAsync(String plainToken, long chatId, String h, long userId, String username, String question) {
        String sessionKey = "bot:" + h + ":" + userId;
        executor.submit(() -> {
            telegram.sendChatAction(plainToken, chatId, "typing");
            String answer = askSync(sessionKey, question);
            try {
                telegram.sendMessage(plainToken, chatId, answer);
                log.info("[AI管家] 已推送回复 user={}({}) chat={}", username, userId, chatId);
            } catch (Exception e) {
                log.error("[AI管家] 回复推送失败 user={} chat={}: {}", userId, chatId, e.getMessage());
            }
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
