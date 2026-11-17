package com.yangyun.app.module.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;

import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import com.yangyun.llmai.common.event.PasswordChangedEvent;
import com.yangyun.llmai.common.security.JwtService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 登录会话存储（Redis）。
 *
 * <p>key 设计（TTL 与 JWT 有效期一致，2 小时）：</p>
 * <pre>
 *   llmai:login:session:&lt;tokenHash&gt;  → LoginSession      单次登录会话
 *   llmai:login:user:&lt;userId&gt;        → Set&lt;tokenHash&gt;   该用户全部会话索引（改密/强制下线）
 * </pre>
 *
 * <p><b>读写失败处理</b>：写入/删除失败只记 WARN，不阻断登录、登出主流程；
 * 读取失败抛 {@link LoginSessionStoreUnavailableException}，由过滤器回退数据库校验。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginSessionStore {

    private static final String SESSION_KEY_PREFIX = "llmai:login:session:";
    private static final String USER_INDEX_KEY_PREFIX = "llmai:login:user:";

    /** 会话 TTL 与 JWT 有效期保持一致，避免 Redis 会话比 token 活得更久。 */
    private static final Duration SESSION_TTL = Duration.ofSeconds(JwtService.EXPIRE_SECONDS);

    /** token 哈希保留的十六进制长度（128 bit，足够避免碰撞且 key 不过长）。 */
    private static final int TOKEN_HASH_LENGTH = 32;

    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * 保存登录会话，并把 tokenHash 加入用户索引。
     *
     * @param session 会话内容
     * @param token 原始 JWT（只用于计算哈希，不落存储）
     */
    public void save(LoginSession session, String token) {
        if (session == null || session.userId() == null || token == null || token.isBlank()) {
            throw new IllegalArgumentException("session.userId 与 token 不可为空");
        }
        String hash = tokenHash(token);
        String userIndexKey = userIndexKey(session.userId());
        try {
            redisTemplate.opsForValue().set(sessionKey(hash), session, SESSION_TTL);
            redisTemplate.opsForSet().add(userIndexKey, hash);
            redisTemplate.expire(userIndexKey, SESSION_TTL);
            log.debug("🔐 登录会话已写入 Redis: userId={}, key={}", session.userId(), sessionKey(hash));
        } catch (DataAccessException e) {
            log.warn("登录会话写入 Redis 失败（不影响本次登录）: userId={}, err={}",
                    session.userId(), e.getMessage());
        }
    }

    /**
     * 按 token 查找会话。
     *
     * @param token 原始 JWT
     * @return 命中返回会话；Redis 正常但会话不存在/过期返回 {@link Optional#empty()}
     * @throws LoginSessionStoreUnavailableException Redis 不可用（调用方应回退数据库校验）
     */
    public Optional<LoginSession> find(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Object raw = redisTemplate.opsForValue().get(sessionKey(tokenHash(token)));
            return raw instanceof LoginSession session ? Optional.of(session) : Optional.empty();
        } catch (DataAccessException e) {
            throw new LoginSessionStoreUnavailableException("读取登录会话失败: " + e.getMessage(), e);
        }
    }

    /**
     * 删除单次登录会话（登出）。
     *
     * <p>Redis 不可用时只记 WARN：调用方已决定"前端清除本地 token"即可完成登出，
     * 不因存储故障让用户卡在登录态。</p>
     */
    public void delete(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        String hash = tokenHash(token);
        try {
            Object raw = redisTemplate.opsForValue().get(sessionKey(hash));
            redisTemplate.delete(sessionKey(hash));
            if (raw instanceof LoginSession session && session.userId() != null) {
                redisTemplate.opsForSet().remove(userIndexKey(session.userId()), hash);
            }
            log.debug("🔓 登录会话已删除: key={}", sessionKey(hash));
        } catch (DataAccessException e) {
            log.warn("删除登录会话失败（前端清除本地 token 即可）: {}", e.getMessage());
        }
    }

    /**
     * 删除某用户的全部会话（改密、强制下线）。
     */
    public void deleteAllOfUser(Long userId) {
        if (userId == null) {
            return;
        }
        String userIndexKey = userIndexKey(userId);
        try {
            Set<Object> hashes = redisTemplate.opsForSet().members(userIndexKey);
            if (hashes != null) {
                for (Object hash : hashes) {
                    redisTemplate.delete(SESSION_KEY_PREFIX + hash);
                }
            }
            redisTemplate.delete(userIndexKey);
            log.info("已清除用户全部登录会话: userId={}, 会话数={}",
                    userId, hashes == null ? 0 : hashes.size());
        } catch (DataAccessException e) {
            // 改密已让 passwordVersion 自增，数据库回退校验路径仍能拦住旧 token
            log.warn("清除用户登录会话失败（旧 token 仍会被 passwordVersion 校验拦住）: userId={}, err={}",
                    userId, e.getMessage());
        }
    }

    /** 密码修改后清除该用户全部会话，使旧 JWT 立即失效。 */
    @EventListener
    public void onPasswordChanged(PasswordChangedEvent event) {
        if (event == null) {
            return;
        }
        log.info("收到密码修改事件，清理登录会话: userId={}, username={}",
                event.userId(), event.username());
        deleteAllOfUser(event.userId());
    }

    /**
     * token 哈希：SHA-256 十六进制前 {@value #TOKEN_HASH_LENGTH} 位。
     *
     * <p>包内可见，便于测试直接复用同一份计算逻辑。</p>
     */
    static String tokenHash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, TOKEN_HASH_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            // JDK 必然提供 SHA-256，走到这里说明运行环境异常
            throw new IllegalStateException("当前 JDK 不支持 SHA-256", e);
        }
    }

    private static String sessionKey(String tokenHash) {
        return SESSION_KEY_PREFIX + tokenHash;
    }

    private static String userIndexKey(Long userId) {
        return USER_INDEX_KEY_PREFIX + userId;
    }
}