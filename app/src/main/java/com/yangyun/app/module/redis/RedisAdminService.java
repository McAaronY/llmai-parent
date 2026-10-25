package com.yangyun.app.module.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.zset.Tuple;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.RedisClientInfo;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Redis 管理后台服务（对应 {@code /api/admin/redis/**}）。
 *
 * <p>提供 Redis 实例状态查询、键浏览、键 CRUD、TTL 设置等功能。
 * 用于管理员在 Web 后台手动维护 Redis 数据。</p>
 *
 * <h3>实现要点</h3>
 * <ul>
 *   <li>键读取使用 {@link StringRedisTemplate}（默认 String 序列化器），读取时不会触发 Jackson 反序列化，
 *       因此可以读取任意类型键（string/hash/list/set/zset）以 raw 字符串返回。</li>
 *   <li>键写入为 String 类型（最常见的运维场景：缓存 token / 配置项 / 临时标记等）。</li>
 *   <li>SCAN 命令代替 KEYS，避免阻塞 Redis（生产环境 KEYS 会卡死整个实例）。</li>
 *   <li>所有异常转为 {@link BusinessException}，由 {@code GlobalExceptionHandler} 转 {@link Result#err}。</li>
 * </ul>
 */
@Service
public class RedisAdminService {

    private static final Logger log = LoggerFactory.getLogger(RedisAdminService.class);

    /** 单次 SCAN 的 COUNT 提示值（SCAN 不是精确分页，是游标分批）。 */

    private static final long SCAN_COUNT = 200L;

    /** 单页最多返回的键数量上限，防止一次拉取过多导致 Web 卡顿。 */
    private static final int MAX_PAGE_SIZE = 1000;

    private final RedisConnectionFactory connectionFactory;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public RedisAdminService(RedisConnectionFactory connectionFactory,
                             StringRedisTemplate stringRedisTemplate,
                             ObjectMapper objectMapper) {
        this.connectionFactory = connectionFactory;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    // ============================================================
    //  Redis 实例信息
    // ============================================================

    /**
     * 获取 Redis 实例总体信息（内存、版本、运行时间、客户端数等）。
     * 通过 INFO 命令获取，按 section 解析。
     */
    public Result<Map<String, Object>> info() {
        Map<String, Object> data = new LinkedHashMap<>();
        try (RedisConnection conn = connectionFactory.getConnection()) {
            Properties server = conn.serverCommands().info("server");
            Properties memory = conn.serverCommands().info("memory");
            Properties clients = conn.serverCommands().info("clients");
            Properties stats = conn.serverCommands().info("stats");
            Properties keyspace = conn.serverCommands().info("keyspace");
            // dbSize 总键数
            Long dbSize = conn.serverCommands().dbSize();

            data.put("server", sectionToMap(server));
            data.put("memory", sectionToMap(memory));
            data.put("clients", sectionToMap(clients));
            data.put("stats", sectionToMap(stats));
            data.put("keyspace", sectionToMap(keyspace));
            data.put("dbSize", dbSize == null ? 0L : dbSize);
        } catch (Exception e) {
            log.warn("[RedisAdmin] 获取 INFO 失败: {}", e.getMessage());
            throw BusinessException.serverError("获取 Redis 信息失败: " + e.getMessage());
        }
        return Resp.ok(data);
    }

    /**
     * 获取数据库键空间摘要（按 db 维度统计）。
     * 返回 {@code List<Map>}，每条形如 {@code {db: "db0", keys: 123, expires: 10, avgTtl: 0}}。
     */
    public Result<List<Map<String, Object>>> keyspaceSummary() {
        List<Map<String, Object>> list = new ArrayList<>();
        try (RedisConnection conn = connectionFactory.getConnection()) {
            Properties ks = conn.serverCommands().info("keyspace");
            ks.forEach((k, v) -> {
                String dbKey = String.valueOf(k); // 例如 db0
                String val = String.valueOf(v);   // keys=123,expires=10,avg_ttl=0
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("db", dbKey);
                Map<String, String> parsed = parseInfoLine(val);
                parsed.forEach(row::put);
                list.add(row);
            });
        } catch (Exception e) {
            log.warn("[RedisAdmin] 获取 keyspace 失败: {}", e.getMessage());
            throw BusinessException.serverError("获取 keyspace 失败: " + e.getMessage());
        }
        return Resp.ok(list);
    }

    /**
     * 获取当前已连接的客户端列表（用于排查连接泄漏）。
     */
    public Result<List<Map<String, Object>>> clientList() {
        List<Map<String, Object>> out = new ArrayList<>();
        try (RedisConnection conn = connectionFactory.getConnection()) {
            List<RedisClientInfo> clients = conn.serverCommands().getClientList();
            for (RedisClientInfo c : clients) {
                Map<String, Object> m = new LinkedHashMap<>();
                // RedisClientInfo 提供标准 CLIENT LIST 字段的统一访问
                m.put("addr", c.getAddressPort());
                m.put("fd", c.getFileDescriptor());
                m.put("name", c.getName());
                m.put("age", c.getAge());
                m.put("idle", c.getIdle());
                m.put("flags", c.getFlags());
                m.put("db", c.getDatabaseId());
                m.put("sub", c.getChannelSubscribtions());
                m.put("psub", c.getPatternSubscrbtions());
                m.put("multi", c.getMultiCommandContext());
                m.put("qbuf", c.getBufferLength());
                m.put("qbufFree", c.getBufferFreeSpace());
                m.put("obl", c.getOutputBufferLength());
                m.put("oll", c.getOutputListLength());
                m.put("omem", c.getOutputBufferMemoryUsage());
                m.put("cmd", c.getLastCommand());
                out.add(m);
            }
        } catch (Exception e) {
            log.warn("[RedisAdmin] CLIENT LIST 失败: {}", e.getMessage());
            throw BusinessException.serverError("获取客户端列表失败: " + e.getMessage());
        }
        return Resp.ok(out);
    }

    // ============================================================
    //  键浏览（SCAN，支持模式匹配）
    // ============================================================

    /**
     * 扫描键列表。SCAN 是游标分批接口（不是精确分页）：
     * <ul>
     *   <li>{@code pattern}：glob 风格，例如 {@code llmai:bot:*}，为空时返回所有键</li>
     *   <li>{@code count}：单批扫描的提示数量（内部 SCAN COUNT），用于控制 Redis 阻塞时长</li>
     *   <li>{@code pageSize}：本次 HTTP 响应最多返回多少个键（前端展示上限）</li>
     *   <li>{@code cursor}：上一次返回的游标，初始为 {@code "0"}；返回的 {@code nextCursor=="0"} 表示扫描完成</li>
     * </ul>
     */
    public Result<Map<String, Object>> scanKeys(String pattern, String cursor, long count, int pageSize) {
        if (cursor == null || cursor.isBlank()) {
            cursor = "0";
        }
        if (count <= 0) {
            count = SCAN_COUNT;
        }
        int limit = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        ScanOptions options = ScanOptions.scanOptions()
                .match(pattern == null || pattern.isBlank() ? "*" : pattern)
                .count(count)
                .build();

        List<Map<String, Object>> keys = new ArrayList<>();
        long scanned = 0;
        String nextCursor;
        try (RedisConnection conn = connectionFactory.getConnection();
             Cursor<byte[]> cur = conn.keyCommands().scan(options)) {
            while (cur.hasNext() && keys.size() < limit) {
                byte[] keyBytes = cur.next();
                String key = new String(keyBytes, StandardCharsets.UTF_8);
                Object typeResult = conn.execute("TYPE", keyBytes);
                Long ttl = conn.keyCommands().ttl(keyBytes); // 秒，-1=无 TTL，-2=键不存在
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", key);
                row.put("type", typeResult == null ? "none" : typeResult.toString());
                row.put("ttl", ttl == null ? -2L : ttl);
                keys.add(row);
                scanned++;
            }
            // 游标 ID 是 String 类型（"0" 表示完成）
            nextCursor = cur.getId() == null ? "0" : cur.getId().getCursorId();
        } catch (Exception e) {
            // 异常连同堆栈一起交给 logger（堆栈才会落到 logs/app.log），不要用 printStackTrace（只进 stdout）
            log.warn("[RedisAdmin] SCAN 失败 (pattern={}): {}", pattern, e.getMessage(), e);
            throw BusinessException.serverError("扫描键失败: " + e.getMessage());
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("keys", keys);
        data.put("cursor", nextCursor);
        data.put("scanned", scanned);
        data.put("hasMore", !"0".equals(nextCursor));
        return Resp.ok(data);
    }

    // ============================================================
    //  键详情（值 + TTL + 类型）
    // ============================================================

    /**
     * 读取键的当前值。
     * <p>按 {@code type} 分支读取：</p>
     * <ul>
     *   <li>string：直接 GET，返回 raw 字符串</li>
     *   <li>hash：HGETALL，返回 Map</li>
     *   <li>list：LRANGE 0 -1，返回 List</li>
     *   <li>set：SMEMBERS，返回 List</li>
     *   <li>zset：ZRANGE WITHSCORES，返回 List&lt;Map&gt;{member, score}</li>
     *   <li>none：键不存在，data 为 null</li>
     * </ul>
     */
    public Result<Map<String, Object>> getKey(String key) {
        if (key == null || key.isBlank()) {
            throw BusinessException.badRequest("key 不能为空");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        try (RedisConnection conn = connectionFactory.getConnection()) {
            DataType type = conn.keyCommands().type(key.getBytes(StandardCharsets.UTF_8));
            data.put("key", key);
            data.put("type", type == null ? "none" : type.code());
            Long ttl = conn.keyCommands().ttl(key.getBytes(StandardCharsets.UTF_8));
            data.put("ttl", ttl == null ? -2L : ttl);
            data.put("exists", type != null && type != DataType.NONE);

            if (type == null || type == DataType.NONE) {
                data.put("value", null);
                return Resp.ok(data);
            }

            switch (type) {
                case STRING -> {
                    byte[] v = conn.stringCommands().get(key.getBytes(StandardCharsets.UTF_8));
                    String s = v == null ? null : new String(v, StandardCharsets.UTF_8);
                    // 尝试 JSON 解码，方便前端展示结构化数据；失败则原样字符串
                    data.put("value", s);
                    data.put("valueAsJson", tryParseJson(s));
                }
                case HASH -> {
                    Map<byte[], byte[]> raw = conn.hashCommands()
                            .hGetAll(key.getBytes(StandardCharsets.UTF_8));
                    Map<String, String> map = new LinkedHashMap<>();
                    raw.forEach((k, v) -> map.put(
                            new String(k, StandardCharsets.UTF_8),
                            new String(v, StandardCharsets.UTF_8)));
                    data.put("value", map);
                }
                case LIST -> {
                    List<byte[]> raw = conn.listCommands()
                            .lRange(key.getBytes(StandardCharsets.UTF_8), 0, -1);
                    List<String> list = new ArrayList<>(raw.size());
                    raw.forEach(b -> list.add(new String(b, StandardCharsets.UTF_8)));
                    data.put("value", list);
                }
                case SET -> {
                    Set<byte[]> raw = conn.setCommands()
                            .sMembers(key.getBytes(StandardCharsets.UTF_8));
                    List<String> list = new ArrayList<>(raw.size());
                    raw.forEach(b -> list.add(new String(b, StandardCharsets.UTF_8)));
                    data.put("value", list);
                }
                case ZSET -> {
                    Set<Tuple> raw = conn.zSetCommands().zRangeWithScores(
                            key.getBytes(StandardCharsets.UTF_8), 0, -1);
                    List<Map<String, Object>> list = new ArrayList<>();
                    for (Tuple t : raw) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("member", t.getValue() == null ? null
                                : new String(t.getValue(), StandardCharsets.UTF_8));
                        row.put("score", t.getScore());
                        list.add(row);
                    }
                    data.put("value", list);
                }
                default -> data.put("value", "(不支持的类型: " + type.code() + ")");
            }
        } catch (Exception e) {
            log.warn("[RedisAdmin] GET 失败 key={}: {}", key, e.getMessage());
            throw BusinessException.serverError("读取键失败: " + e.getMessage());
        }
        return Resp.ok(data);
    }

    // ============================================================
    //  键写入
    // ============================================================

    /**
     * 创建 / 修改 String 类型键。可选 TTL（秒）。键已存在则覆盖。
     */
    public Result<Map<String, Object>> setString(String key, String value, Long ttlSeconds) {
        if (key == null || key.isBlank()) {
            throw BusinessException.badRequest("key 不能为空");
        }
        if (value == null) {
            throw BusinessException.badRequest("value 不能为空（删除请用 DELETE 接口）");
        }
        try {
            if (ttlSeconds == null || ttlSeconds <= 0) {
                stringRedisTemplate.opsForValue().set(key, value);
            } else {
                stringRedisTemplate.opsForValue().set(key, value, Duration.ofSeconds(ttlSeconds));
            }
            log.info("[RedisAdmin] SET key={} ttl={}s len={}", key, ttlSeconds, value.length());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("key", key);
            data.put("ttl", ttlSeconds == null ? -1L : ttlSeconds);
            data.put("length", value.length());
            return Resp.ok(data);
        } catch (Exception e) {
            log.warn("[RedisAdmin] SET 失败 key={}: {}", key, e.getMessage());
            throw BusinessException.serverError("写入键失败: " + e.getMessage());
        }
    }

    // ============================================================
    //  键删除
    // ============================================================

    /**
     * 删除单个键。返回是否真正删除（false 表示键本来就不存在）。
     */
    public Result<Map<String, Object>> deleteKey(String key) {
        if (key == null || key.isBlank()) {
            throw BusinessException.badRequest("key 不能为空");
        }
        try {
            Boolean removed = stringRedisTemplate.delete(key);
            log.info("[RedisAdmin] DEL key={} removed={}", key, removed);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("key", key);
            data.put("removed", Boolean.TRUE.equals(removed));
            return Resp.ok(data);
        } catch (Exception e) {
            log.warn("[RedisAdmin] DEL 失败 key={}: {}", key, e.getMessage());
            throw BusinessException.serverError("删除键失败: " + e.getMessage());
        }
    }

    /**
     * 批量删除（按模式匹配，使用 SCAN + DEL，避免 KEYS 阻塞）。
     * 返回实际删除数量。
     */
    public Result<Map<String, Object>> deleteByPattern(String pattern) {
        if (pattern == null || pattern.isBlank()) {
            throw BusinessException.badRequest("pattern 不能为空（必须显式给出，避免误删全库）");
        }
        if ("*".equals(pattern.trim())) {
            // 安全护栏：禁止一键清库，必须在 service 层另开 FLUSHDB 接口并明确操作语义
            throw BusinessException.badRequest("禁止使用 '*' 通配删除，请细化 pattern");
        }
        long removed = 0;
        long scanned = 0;
        try (RedisConnection conn = connectionFactory.getConnection()) {
            ScanOptions options = ScanOptions.scanOptions().match(pattern).count(SCAN_COUNT).build();
            try (Cursor<byte[]> cur = conn.keyCommands().scan(options)) {
                while (cur.hasNext()) {
                    byte[] keyBytes = cur.next();
                    scanned++;
                    Long n = conn.keyCommands().del(keyBytes);
                    if (n != null) {
                        removed += n;
                    }
                    // 单批上限保护：超过 MAX_PAGE_SIZE 就不再继续（防止误删大量数据时无法挽回）
                    if (removed >= MAX_PAGE_SIZE) {
                        log.warn("[RedisAdmin] DEL pattern={} 命中上限 {} 条，已停止（剩余未删）",
                                pattern, MAX_PAGE_SIZE);
                        break;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[RedisAdmin] DEL pattern 失败 ({}): {}", pattern, e.getMessage());
            throw BusinessException.serverError("按模式删除失败: " + e.getMessage());
        }
        log.info("[RedisAdmin] DEL pattern={} scanned={} removed={}", pattern, scanned, removed);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pattern", pattern);
        data.put("scanned", scanned);
        data.put("removed", removed);
        data.put("truncated", removed >= MAX_PAGE_SIZE);
        return Resp.ok(data);
    }

    // ============================================================
    //  TTL
    // ============================================================

    /**
     * 设置键的 TTL（秒）。{@code ttlSeconds <= 0} 表示清除 TTL（持久化）。
     */
    public Result<Map<String, Object>> setTtl(String key, long ttlSeconds) {
        if (key == null || key.isBlank()) {
            throw BusinessException.badRequest("key 不能为空");
        }
        try (RedisConnection conn = connectionFactory.getConnection()) {
            Boolean ok;
            if (ttlSeconds <= 0) {
                ok = conn.keyCommands().persist(key.getBytes(StandardCharsets.UTF_8));
            } else {
                ok = conn.keyCommands().expire(key.getBytes(StandardCharsets.UTF_8), ttlSeconds);
            }
            Long ttl = conn.keyCommands().ttl(key.getBytes(StandardCharsets.UTF_8));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("key", key);
            data.put("ttl", ttl == null ? -2L : ttl);
            data.put("applied", Boolean.TRUE.equals(ok));
            return Resp.ok(data);
        } catch (Exception e) {
            log.warn("[RedisAdmin] EXPIRE 失败 key={}: {}", key, e.getMessage());
            throw BusinessException.serverError("设置 TTL 失败: " + e.getMessage());
        }
    }

    // ============================================================
    //  工具：INFO 行解析
    // ============================================================

    /** 把 {@link Properties} 转为有序 Map，方便前端展示。 */
    private static Map<String, String> sectionToMap(Properties p) {
        Map<String, String> m = new LinkedHashMap<>();
        p.forEach((k, v) -> m.put(String.valueOf(k), String.valueOf(v)));
        return m;
    }

    /** 把 {@code keys=123,expires=10,avg_ttl=0} 这种值字符串解析成 Map。 */
    private static Map<String, String> parseInfoLine(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return m;
        }
        for (String part : raw.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            m.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
        }
        return m;
    }

    /**
     * 尝试把字符串解析为 JSON 树，方便前端用 JSON 视图展示。
     * 解析失败返回 null（让前端按字符串展示）。
     */
    private Object tryParseJson(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        char first = s.trim().charAt(0);
        if (first != '{' && first != '[' && first != '"') {
            return null;
        }
        try {
            return objectMapper.readTree(s);
        } catch (Exception ignore) {
            return null;
        }
    }
}