package com.yangyun.llmai.bot;

import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存 Bot 注册表（对应 Go bot.go 的 botClients，以明文 token 为 key）。
 *
 * <p>优化（迁移点 1）：本地 ConcurrentHashMap 作为 L1 缓存，
 * Redis SET bot:active 作为 L2 持久层——重启后可快速恢复、多实例可对账。
 * put/remove 双写；Redis 故障时自动降级为纯内存模式。</p>
 */
@Slf4j
@Component
public class BotRegistry {

    /** key = 明文 botToken */
    private final Map<String, String> clients = new ConcurrentHashMap<>();

    private final BotRedisRepository redisRepo;

    public BotRegistry(BotRedisRepository redisRepo) {
        this.redisRepo = redisRepo;
    }

    public boolean contains(String plainToken) {
        return plainToken != null && clients.containsKey(plainToken);
    }

    public void put(String plainToken) {
        if (plainToken == null) {
            return;
        }
        boolean added = clients.put(plainToken, plainToken) == null;
        if (added) {
            log.info("[Registry] 注册 Bot 尾号={}，内存数量={}", Tokens.mask(plainToken), clients.size());
        }
        redisRepo.addActiveBot(plainToken);
    }

    public void remove(String plainToken) {
        if (plainToken == null) {
            return;
        }
        if (clients.remove(plainToken) != null) {
            log.info("[Registry] 移除 Bot 尾号={}，内存数量={}", Tokens.mask(plainToken), clients.size());
        }
        redisRepo.removeActiveBot(plainToken);
    }

    public int size() {
        return clients.size();
    }

    /** 本地内存中的全部明文 token（勿外泄，仅供启动恢复/对账使用）。 */
    public Set<String> localTokens() {
        return Set.copyOf(clients.keySet());
    }

    /**
     * 与 Redis 对账：以内存为准清理 Redis 中的陈旧 token。
     * 启动初始化完成后调用。
     */
    public void reconcileWithRedis() {
        Set<String> remote = redisRepo.activeBots();
        int stale = 0;
        for (String t : remote) {
            if (!clients.containsKey(t)) {
                redisRepo.removeActiveBot(t);
                stale++;
                log.info("[Registry] 清理 Redis 陈旧 Bot 尾号={}", Tokens.mask(t));
            }
        }
        log.info("[Registry] Redis 对账完成：内存={} Redis={} 清理陈旧={}",
                clients.size(), remote.size(), stale);
    }
}
