package com.yangyun.llmai.bot.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.bot.BotRegistry;
import com.yangyun.llmai.bot.mute.MuteService;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.TUserEntity;
import com.yangyun.llmai.common.db.mapper.TUserMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bot 后台管理（迁移点 5）：运行状态、禁言管理、运行配置、排行榜、
 * 最近消息流水、用户缓存维护。
 *
 * <p>入参 token 与既有 /api/bot/** 一致，均为 AES 密文 hex；
 * 本服务负责解密并派生 Redis key 哈希。</p>
 *
 * <p><b>响应统一：</b>所有方法直接返回 {@link Result}，序列化后字段
 * 固定为 {@code code}/{@code message}/{@code data}。供 {@code BotAdminController}
 * 直接透传给前端（Controller 不再二次包装）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotAdminService {

    /** 允许后台写入的配置白名单。 */
    private static final Set<String> CONFIG_KEYS = Set.of("aiReplyEnabled", "welcomeMessage");

    private final AesCipher aesCipher;
    private final BotRegistry registry;
    private final BotRedisRepository redis;
    private final MuteService muteService;
    private final TUserMapper tUserMapper;
    private final TelegramClient telegram;

    // ==================== 运行状态 ====================

    /** 运行时总览：内存/Redis 注册数、JVM 运行时长、当日统计。 */
    public Result<Map<String, Object>> status() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("registrySize", registry.size());
        data.put("redisActiveBots", redis.activeBots().size());
        data.put("jvmUptimeSeconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000);
        data.put("timestamp", new java.util.Date());
        return Resp.ok(data);
    }

    /** 在线 Bot 列表（token 仅展示尾号）。 */
    public Result<List<Map<String, Object>>> onlineBots() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String plain : registry.localTokens()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tokenTail", Tokens.mask(plain));
            item.put("hash", Tokens.sha256(plain));
            item.put("todayStat", redis.todayStat(Tokens.sha256(plain)));
            out.add(item);
        }
        log.info("[后台] 查询在线 Bot 数量={}", out.size());
        return Resp.ok(out);
    }

    // ==================== 禁言管理 ====================

    /**
     * 禁言用户。
     *
     * @param nativeRestrict true 时叠加 Telegram 原生群禁言（需 Bot 为群管理员）
     */
    public Result<Map<String, Object>> muteUser(String cipherToken, long userId, int minutes,
                                                String reason, boolean nativeRestrict) {
        String plain = requireBot(cipherToken);
        String h = Tokens.sha256(plain);
        long seconds = muteService.mute(h, userId, minutes, reason);
        if (nativeRestrict) {
            nativeRestrict(plain, userId, true);
        }
        log.info("[后台] 禁言生效 user={} minutes={} native={}", userId, minutes, nativeRestrict);
        return Resp.ok(Map.of("muted", userId, "seconds", seconds));
    }

    public Result<Map<String, Object>> unmuteUser(String cipherToken, long userId, boolean nativeUnrestrict) {
        String plain = requireBot(cipherToken);
        String h = Tokens.sha256(plain);
        boolean existed = muteService.unmute(h, userId);
        if (nativeUnrestrict) {
            nativeRestrict(plain, userId, false);
        }
        log.info("[后台] 解禁完成 user={} existed={}", userId, existed);
        return Resp.ok(Map.of("unmuted", userId, "existed", existed));
    }

    public Result<List<Map<String, Object>>> listMutes(String cipherToken) {
        return Resp.ok(muteService.listMutes(Tokens.sha256(requireBot(cipherToken))));
    }

    private void nativeRestrict(String plain, long userId, boolean restrict) {
        try {
            TUserEntity tu = tUserMapper.selectOne(
                    new LambdaQueryWrapper<TUserEntity>().eq(TUserEntity::getUserId, userId));
            if (tu == null || tu.getChatId() == null || tu.getChatId() == 0) {
                log.warn("[后台] 原生禁言跳过：未找到 chatId user={}", userId);
                return;
            }
            if (restrict) {
                telegram.restrictChatMember(plain, tu.getChatId(), userId, 0);
            } else {
                telegram.unrestrictChatMember(plain, tu.getChatId(), userId);
            }
        } catch (Exception e) {
            // 常见于私聊场景（Telegram 不允许 restrict 私聊），只告警不影响业务级禁言
            log.warn("[后台] Telegram 原生禁言/解禁失败 user={}: {}", userId, e.getMessage());
        }
    }

    // ==================== 运行配置 ====================

    public Result<Map<String, String>> getConfig(String cipherToken) {
        return Resp.ok(redis.configAll(Tokens.sha256(requireBot(cipherToken))));
    }

    /** 写入配置（键必须在白名单内）。 */
    public Result<Void> putConfig(String cipherToken, Map<String, String> config) {
        String h = Tokens.sha256(requireBot(cipherToken));
        if (config == null || config.isEmpty()) {
            return Resp.err(400, "config 不能为空");
        }
        for (String k : config.keySet()) {
            if (!CONFIG_KEYS.contains(k)) {
                return Resp.err(400, "不支持的配置项: " + k + "，允许：" + CONFIG_KEYS);
            }
        }
        config.forEach((k, v) -> redis.putConfig(h, k, v));
        log.info("[后台] 配置更新 hash={} keys={}", Tokens.mask(h), config.keySet());
        return Resp.okMsg("Config updated");
    }

    // ==================== 排行榜 / 最近消息 ====================

    public Result<List<Map<String, Object>>> rank(String cipherToken, int topN) {
        String h = Tokens.sha256(requireBot(cipherToken));
        List<Map<String, Object>> out = new ArrayList<>();
        int safeTopN = Math.max(1, Math.min(topN, 100));
        int i = 1;
        for (var t : redis.topPlayers(h, safeTopN)) {
            long uid = Long.parseLong(String.valueOf(t.getValue()));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("rank", i++);
            item.put("userId", uid);
            String name = redis.playerName(h, uid);
            item.put("username", name == null ? "" : name);
            item.put("wins", t.getScore() == null ? 0 : t.getScore().intValue());
            out.add(item);
        }
        return Resp.ok(out);
    }

    /** 最近消息流水（来自 Redis 环形队列，非 DB 全量）。 */
    public Result<List<Object>> recentMessages(String cipherToken, int limit) {
        String h = Tokens.sha256(requireBot(cipherToken));
        List<Object> out = new ArrayList<>();
        for (String json : redis.recentMessages(h, limit)) {
            try {
                out.add(new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class));
            } catch (Exception e) {
                log.warn("[后台] 最近消息解析失败: {}", e.getMessage());
            }
        }
        return Resp.ok(out);
    }

    // ==================== 用户缓存 ====================

    /** 用户档案：DB 记录 + Redis 缓存合并展示。 */
    public Result<Map<String, Object>> userProfile(String cipherToken, long userId) {
        String h = Tokens.sha256(requireBot(cipherToken));
        TUserEntity db = tUserMapper.selectOne(
                new LambdaQueryWrapper<TUserEntity>().eq(TUserEntity::getUserId, userId));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("db", db);
        data.put("cache", redis.userCache(h, userId));
        return Resp.ok(data);
    }

    public Result<Void> deleteUserCache(String cipherToken, long userId) {
        String h = Tokens.sha256(requireBot(cipherToken));
        redis.evictUser(h, userId);
        log.info("[后台] 已清除用户缓存 user={}", userId);
        return Resp.okMsg("Cache evicted");
    }

    // ==================== 私有辅助 ====================

    private String requireBot(String encryptedToken) {
        try {
            String plain = aesCipher.decrypt(encryptedToken);
            if (!registry.contains(plain)) {
                throw new BusinessException(400, "Bot not found");
            }
            return plain;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(400, "Failed to decrypt token");
        }
    }
}
