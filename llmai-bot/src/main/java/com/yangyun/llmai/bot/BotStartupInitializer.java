package com.yangyun.llmai.bot;

import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import com.yangyun.llmai.common.config.AppProperties;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.mapper.TUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 启动后异步初始化 Bot（对应迁移规格 5.7 第 5 步）：
 * 查询「至少有一条 t_users 记录且 active=1」的密文 token，
 * 逐条 AES 解密 → setWebhook({webhookURL}{明文token}) → 放入内存 Bot 表。
 *
 * <p>优化（迁移点 1）：注册完成后与 Redis bot:active 集合对账，
 * 清理陈旧条目，保证多实例/重启场景下 Redis 与内存一致。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BotStartupInitializer implements ApplicationRunner {

    private final TUserMapper tUserMapper;
    private final BotRegistry botRegistry;
    private final AesCipher aesCipher;
    private final TelegramClient telegram;
    private final AppProperties props;

    @Override
    public void run(ApplicationArguments args) {
        // 异步：不阻塞启动流程（一次性）
        CompletableFuture.runAsync(this::initBots)
                .exceptionally(e -> {
                    log.error("Bot 初始化失败", e);
                    return null;
                });
    }

    private void initBots() {
        if (!props.botEnvReady()) {
            log.warn("KEY / webhookURL 未配置，跳过 Bot 初始化");
            return;
        }
        List<String> encryptedTokens = tUserMapper.selectActiveBotTokens();
        log.info("[Bot初始化] 待初始化 Bot 数量: {}", encryptedTokens.size());
        int ok = 0, fail = 0;
        for (String cipher : encryptedTokens) {
            String plain;
            try {
                plain = aesCipher.decrypt(cipher);
            } catch (Exception e) {
                log.warn("[Bot初始化] 解密失败，跳过该 Bot: {}", e.getMessage());
                fail++;
                continue;
            }
            if (plain == null || plain.isBlank()) {
                log.warn("[Bot初始化] 解密结果为空，跳过该 Bot");
                fail++;
                continue;
            }
            if (botRegistry.contains(plain)) {
                ok++;
                continue;
            }
            try {
                telegram.setWebhook(plain, props.getWebhookUrl() + plain);
                botRegistry.put(plain); // 双写内存 + Redis
                ok++;
                log.info("[Bot初始化] webhook 恢复成功（尾号 {}）", Tokens.mask(plain));
            } catch (Exception e) {
                fail++;
                log.warn("[Bot初始化] setWebhook 失败，跳过该 Bot（尾号 {}）: {}",
                        Tokens.mask(plain), e.getMessage());
            }
        }
        log.info("[Bot初始化] 完成：成功={} 失败={} 内存注册总数={}", ok, fail, botRegistry.size());
        // 与 Redis 活跃集合对账，清理陈旧条目
        try {
            botRegistry.reconcileWithRedis();
        } catch (Exception e) {
            log.warn("[Bot初始化] Redis 对账失败（不影响运行）: {}", e.getMessage());
        }
    }
}
