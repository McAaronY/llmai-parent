package com.yangyun.app.module.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisHashCommands;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.connection.RedisListCommands;
import org.springframework.data.redis.connection.RedisServerCommands;
import org.springframework.data.redis.connection.RedisSetCommands;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.connection.RedisZSetCommands;
import org.springframework.data.redis.connection.zset.DefaultTuple;
import org.springframework.data.redis.connection.zset.Tuple;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.types.RedisClientInfo;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisAdminService} 单元测试。
 *
 * <p>不连真实 Redis：把 {@link RedisConnectionFactory} / {@link StringRedisTemplate}
 * 全部 mock，验证 Service 各分支：</p>
 * <ul>
 *   <li>INFO 解析（keyspace 字段、dbSize）</li>
 *   <li>SCAN 游标分页与 hasMore</li>
 *   <li>GET 按类型分支（string/hash/list/set/zset）</li>
 *   <li>SET 写值与 TTL</li>
 *   <li>DEL 单键</li>
 *   <li>DEL pattern 禁止 '*'</li>
 *   <li>EXPIRE / PERSIST</li>
 *   <li>参数校验（空 key 等业务异常）</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class RedisAdminServiceTest {

    @Mock
    private RedisConnectionFactory connectionFactory;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private RedisConnection conn;
    @Mock
    private RedisServerCommands serverCommands;
    @Mock
    private RedisKeyCommands keyCommands;
    @Mock
    private ValueOperations<String, String> valueOps;

    private final ObjectMapper om = new ObjectMapper();

    private RedisAdminService service;

    @BeforeEach
    void setUp() {
        service = new RedisAdminService(connectionFactory, stringRedisTemplate, om);
        // lenient: 不同测试只用其中一部分 mock，其他视为多余 stubbing
        lenient().when(connectionFactory.getConnection()).thenReturn(conn);
        lenient().when(conn.serverCommands()).thenReturn(serverCommands);
        lenient().when(conn.keyCommands()).thenReturn(keyCommands);
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
    }

    // ============================================================
    //  info()
    // ============================================================

    @Test
    @DisplayName("info() 聚合 server/memory/clients/stats/keyspace + dbSize")
    void infoAggregatesSections() {
        Properties server = new Properties();
        server.setProperty("redis_version", "7.2.4");
        server.setProperty("uptime_in_seconds", "12345");
        Properties memory = new Properties();
        memory.setProperty("used_memory_human", "1.50M");
        Properties clients = new Properties();
        clients.setProperty("connected_clients", "3");
        Properties stats = new Properties();
        stats.setProperty("total_commands_processed", "100");
        Properties keyspace = new Properties();
        keyspace.setProperty("db0", "keys=42,expires=5,avg_ttl=0");
        when(serverCommands.info("server")).thenReturn(server);
        when(serverCommands.info("memory")).thenReturn(memory);
        when(serverCommands.info("clients")).thenReturn(clients);
        when(serverCommands.info("stats")).thenReturn(stats);
        when(serverCommands.info("keyspace")).thenReturn(keyspace);
        when(serverCommands.dbSize()).thenReturn(42L);

        Result<Map<String, Object>> resp = service.info();
        assertThat(resp.getCode()).isEqualTo(200);
        Map<String, Object> data = resp.getData();
        assertThat(data).containsKeys("server", "memory", "clients", "stats", "keyspace", "dbSize");
        assertThat(data.get("dbSize")).isEqualTo(42L);
        @SuppressWarnings("unchecked")
        Map<String, String> serverMap = (Map<String, String>) data.get("server");
        assertThat(serverMap.get("redis_version")).isEqualTo("7.2.4");
    }

    // ============================================================
    //  keyspaceSummary()
    // ============================================================

    @Test
    @DisplayName("keyspaceSummary() 解析 db0 统计")
    void keyspaceSummaryParse() {
        Properties ks = new Properties();
        ks.setProperty("db0", "keys=10,expires=2,avg_ttl=3000");
        when(serverCommands.info("keyspace")).thenReturn(ks);

        Result<List<Map<String, Object>>> resp = service.keyspaceSummary();
        assertThat(resp.getCode()).isEqualTo(200);
        List<Map<String, Object>> rows = resp.getData();
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("db")).isEqualTo("db0");
        assertThat(row.get("keys")).isEqualTo("10");
        assertThat(row.get("expires")).isEqualTo("2");
        assertThat(row.get("avg_ttl")).isEqualTo("3000");
    }

    // ============================================================
    //  clientList()
    // ============================================================

    @Test
    @DisplayName("clientList() 把 RedisClientInfo 转为 Map 列表")
    void clientListConvert() {
        RedisClientInfo c = mock(RedisClientInfo.class);
        when(c.getAddressPort()).thenReturn("127.0.0.1:6379");
        when(c.getFileDescriptor()).thenReturn("7");
        when(c.getName()).thenReturn("client-1");
        when(c.getAge()).thenReturn(100L);
        when(c.getIdle()).thenReturn(5L);
        when(c.getFlags()).thenReturn("N");
        when(c.getDatabaseId()).thenReturn(0L);
        when(c.getChannelSubscribtions()).thenReturn(0L);
        when(c.getPatternSubscrbtions()).thenReturn(0L);
        when(c.getMultiCommandContext()).thenReturn(0L);
        when(c.getBufferLength()).thenReturn(0L);
        when(c.getBufferFreeSpace()).thenReturn(0L);
        when(c.getOutputBufferLength()).thenReturn(0L);
        when(c.getOutputListLength()).thenReturn(0L);
        when(c.getOutputBufferMemoryUsage()).thenReturn(0L);
        when(c.getLastCommand()).thenReturn("INFO");
        when(serverCommands.getClientList()).thenReturn(List.of(c));

        Result<List<Map<String, Object>>> resp = service.clientList();
        assertThat(resp.getCode()).isEqualTo(200);
        List<Map<String, Object>> rows = resp.getData();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("addr")).isEqualTo("127.0.0.1:6379");
        assertThat(rows.get(0).get("cmd")).isEqualTo("INFO");
        assertThat(rows.get(0).get("fd")).isEqualTo("7");
    }

    // ============================================================
    //  scanKeys()
    // ============================================================

    @Test
    @DisplayName("scanKeys() 走 SCAN，按 pageSize 截断并返回 nextCursor/hasMore")
    @SuppressWarnings("unchecked")
    void scanKeysRespectsLimitAndCursor() {
        Cursor<byte[]> cursor = mock(Cursor.class);
        Iterator<byte[]> it = List.of(
                "a:1".getBytes(StandardCharsets.UTF_8),
                "a:2".getBytes(StandardCharsets.UTF_8),
                "a:3".getBytes(StandardCharsets.UTF_8)
        ).iterator();
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        // 游标 "0" 表示结束
        Cursor.CursorId zero = Cursor.CursorId.of("0");
        when(cursor.getId()).thenReturn(zero);
        when(keyCommands.scan(any(ScanOptions.class))).thenReturn(cursor);

        // TYPE 已由 conn.execute("TYPE", key) 读取，这里不再打 type() 的桩（strict stubbing 会报多余打桩）
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);

        Result<Map<String, Object>> resp = service.scanKeys("a:*", "0", 200L, 2);
        assertThat(resp.getCode()).isEqualTo(200);
        Map<String, Object> data = resp.getData();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) data.get("keys");
        assertThat(keys).hasSize(2); // pageSize=2 截断
        assertThat(data.get("cursor")).isEqualTo("0");
        assertThat(data.get("hasMore")).isEqualTo(false);
        assertThat(data.get("scanned")).isEqualTo(2L);
    }

    @Test
    @DisplayName("scanKeys() 游标非 0 时 hasMore=true")
    @SuppressWarnings("unchecked")
    void scanKeysHasMoreWhenCursorNotZero() {
        Cursor<byte[]> cursor = mock(Cursor.class);
        Iterator<byte[]> it = List.<byte[]>of("x".getBytes(StandardCharsets.UTF_8)).iterator();
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        Cursor.CursorId nonZero = Cursor.CursorId.of("17");
        when(cursor.getId()).thenReturn(nonZero);
        when(keyCommands.scan(any(ScanOptions.class))).thenReturn(cursor);
        // TYPE 已由 conn.execute("TYPE", key) 读取，这里不再打 type() 的桩（strict stubbing 会报多余打桩）
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);

        Result<Map<String, Object>> resp = service.scanKeys(null, "0", 100L, 50);
        Map<String, Object> data = resp.getData();
        assertThat(data.get("hasMore")).isEqualTo(true);
        assertThat(data.get("cursor")).isEqualTo("17");
    }

    @Test
    @DisplayName("scanKeys() 显式传 pattern=null/空白 → 默认 '*'")
    @SuppressWarnings("unchecked")
    void scanKeysPatternDefaultsToStar() {
        Cursor<byte[]> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(false);
        when(cursor.getId()).thenReturn(Cursor.CursorId.of("0"));
        when(keyCommands.scan(any(ScanOptions.class))).thenReturn(cursor);

        service.scanKeys("   ", "0", 100L, 10);

        ArgumentCaptor<ScanOptions> cap = ArgumentCaptor.forClass(ScanOptions.class);
        verify(keyCommands).scan(cap.capture());
        assertThat(cap.getValue().getPattern()).isEqualTo("*");
        assertThat(cap.getValue().getCount()).isEqualTo(100L);
    }

    // ============================================================
    //  getKey() —— String
    // ============================================================

    @Test
    @DisplayName("getKey() STRING 类型返回原始字符串 + JSON 解析（如果可解析）")
    void getKeyString() {
        RedisStringCommands stringCommands = mock(RedisStringCommands.class);
        when(conn.stringCommands()).thenReturn(stringCommands);
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.STRING);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(60L);
        when(stringCommands.get(any(byte[].class))).thenReturn("\"hello\"".getBytes(StandardCharsets.UTF_8));

        Result<Map<String, Object>> resp = service.getKey("k1");
        Map<String, Object> data = resp.getData();
        assertThat(data.get("type")).isEqualTo("string");
        assertThat(data.get("ttl")).isEqualTo(60L);
        assertThat(data.get("value")).isEqualTo("\"hello\"");
        assertThat(data.get("valueAsJson")).isNotNull();
        assertThat(data.get("valueAsJson").toString()).isEqualTo("\"hello\"");
    }

    @Test
    @DisplayName("getKey() 键不存在时 type=none, exists=false")
    void getKeyMissing() {
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.NONE);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-2L);

        Result<Map<String, Object>> resp = service.getKey("missing");
        Map<String, Object> data = resp.getData();
        assertThat(data.get("type")).isEqualTo("none");
        assertThat(data.get("exists")).isEqualTo(false);
        assertThat(data.get("value")).isNull();
    }

    @Test
    @DisplayName("getKey() HASH 类型返回 Map")
    void getKeyHash() {
        RedisHashCommands hashCommands = mock(RedisHashCommands.class);
        when(conn.hashCommands()).thenReturn(hashCommands);
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.HASH);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);
        Map<byte[], byte[]> raw = new LinkedHashMap<>();
        raw.put("f1".getBytes(StandardCharsets.UTF_8), "v1".getBytes(StandardCharsets.UTF_8));
        raw.put("f2".getBytes(StandardCharsets.UTF_8), "v2".getBytes(StandardCharsets.UTF_8));
        when(hashCommands.hGetAll(any(byte[].class))).thenReturn(raw);

        Result<Map<String, Object>> resp = service.getKey("h:1");
        Map<String, Object> data = resp.getData();
        assertThat(data.get("type")).isEqualTo("hash");
        @SuppressWarnings("unchecked")
        Map<String, String> value = (Map<String, String>) data.get("value");
        assertThat(value).containsEntry("f1", "v1").containsEntry("f2", "v2");
    }

    @Test
    @DisplayName("getKey() LIST 类型返回 List")
    void getKeyList() {
        RedisListCommands listCommands = mock(RedisListCommands.class);
        when(conn.listCommands()).thenReturn(listCommands);
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.LIST);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);
        when(listCommands.lRange(any(byte[].class), eq(0L), eq(-1L)))
                .thenReturn(List.of("a".getBytes(StandardCharsets.UTF_8), "b".getBytes(StandardCharsets.UTF_8)));

        Result<Map<String, Object>> resp = service.getKey("l:1");
        @SuppressWarnings("unchecked")
        List<String> value = (List<String>) resp.getData().get("value");
        assertThat(value).containsExactly("a", "b");
    }

    @Test
    @DisplayName("getKey() SET 类型返回 List")
    void getKeySet() {
        RedisSetCommands setCommands = mock(RedisSetCommands.class);
        when(conn.setCommands()).thenReturn(setCommands);
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.SET);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);
        when(setCommands.sMembers(any(byte[].class)))
                .thenReturn(Set.of("x".getBytes(StandardCharsets.UTF_8), "y".getBytes(StandardCharsets.UTF_8)));

        Result<Map<String, Object>> resp = service.getKey("s:1");
        @SuppressWarnings("unchecked")
        List<String> value = (List<String>) resp.getData().get("value");
        assertThat(value).containsExactlyInAnyOrder("x", "y");
    }

    @Test
    @DisplayName("getKey() ZSET 类型返回 List<Map{score,member}>")
    void getKeyZset() {
        RedisZSetCommands zsetCommands = mock(RedisZSetCommands.class);
        when(conn.zSetCommands()).thenReturn(zsetCommands);
        when(keyCommands.type(any(byte[].class))).thenReturn(DataType.ZSET);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);

        Set<Tuple> tuples = Set.of(
                new DefaultTuple("alice".getBytes(StandardCharsets.UTF_8), 10.0),
                new DefaultTuple("bob".getBytes(StandardCharsets.UTF_8), 20.0));
        when(zsetCommands.zRangeWithScores(any(byte[].class), eq(0L), eq(-1L))).thenReturn(tuples);

        Result<Map<String, Object>> resp = service.getKey("z:1");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> value = (List<Map<String, Object>>) resp.getData().get("value");
        assertThat(value).hasSize(2);
        assertThat(value.get(0)).containsKey("member");
        assertThat(value.get(0)).containsKey("score");
    }

    @Test
    @DisplayName("getKey() 校验：空 key → 400 BusinessException")
    void getKeyBlank() {
        assertThatThrownBy(() -> service.getKey(""))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(400));
    }

    // ============================================================
    //  setString()
    // ============================================================

    @Test
    @DisplayName("setString() 不传 TTL → 直接写值")
    void setStringNoTtl() {
        Result<Map<String, Object>> resp = service.setString("k", "v", null);
        assertThat(resp.getCode()).isEqualTo(200);
        verify(valueOps).set("k", "v");
        verify(valueOps, never()).set(any(), any(), any(Duration.class));
        assertThat(resp.getData()).containsEntry("length", 1);
    }

    @Test
    @DisplayName("setString() 传 TTL → 走 SET key value EX seconds")
    void setStringWithTtl() {
        Result<Map<String, Object>> resp = service.setString("k", "v", 30L);
        assertThat(resp.getCode()).isEqualTo(200);
        verify(valueOps).set(eq("k"), eq("v"), eq(Duration.ofSeconds(30)));
        assertThat(resp.getData()).containsEntry("ttl", 30L);
    }

    @Test
    @DisplayName("setString() ttl<=0 视为不带 TTL")
    void setStringTtlZeroTreatedAsNoTtl() {
        service.setString("k", "v", 0L);
        verify(valueOps).set("k", "v");
    }

    @Test
    @DisplayName("setString() null value → 400 BusinessException（空串是合法 value）")
    void setStringNullValue() {
        assertThatThrownBy(() -> service.setString("k", null, null))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(400));
    }

    @Test
    @DisplayName("setString() 空字符串是合法 value（Redis 允许）")
    void setStringEmptyValueAllowed() {
        Result<Map<String, Object>> resp = service.setString("k", "", null);
        assertThat(resp.getCode()).isEqualTo(200);
        verify(valueOps).set("k", "");
        assertThat(resp.getData()).containsEntry("length", 0);
    }

    // ============================================================
    //  deleteKey()
    // ============================================================

    @Test
    @DisplayName("deleteKey() 存在 → removed=true")
    void deleteKeyExisting() {
        when(stringRedisTemplate.delete("k")).thenReturn(Boolean.TRUE);
        Result<Map<String, Object>> resp = service.deleteKey("k");
        assertThat(resp.getCode()).isEqualTo(200);
        assertThat(resp.getData().get("removed")).isEqualTo(true);
    }

    @Test
    @DisplayName("deleteKey() 不存在 → removed=false")
    void deleteKeyMissing() {
        when(stringRedisTemplate.delete("k")).thenReturn(Boolean.FALSE);
        Result<Map<String, Object>> resp = service.deleteKey("k");
        assertThat(resp.getData().get("removed")).isEqualTo(false);
    }

    // ============================================================
    //  deleteByPattern()
    // ============================================================

    @Test
    @DisplayName("deleteByPattern() 禁止 pattern='*' → 400")
    @SuppressWarnings("unchecked")
    void deleteByPatternRejectStar() {
        assertThatThrownBy(() -> service.deleteByPattern("*"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(400));
        // 不应触发 SCAN
        verify(keyCommands, never()).scan(any(ScanOptions.class));
    }

    @Test
    @DisplayName("deleteByPattern() SCAN+DEL，返回 scanned/removed/truncated")
    @SuppressWarnings("unchecked")
    void deleteByPatternNormal() {
        Cursor<byte[]> cursor = mock(Cursor.class);
        Iterator<byte[]> it = List.of(
                "k:1".getBytes(StandardCharsets.UTF_8),
                "k:2".getBytes(StandardCharsets.UTF_8)
        ).iterator();
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        when(keyCommands.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(keyCommands.del(any(byte[].class))).thenReturn(1L);

        Result<Map<String, Object>> resp = service.deleteByPattern("k:*");
        assertThat(resp.getCode()).isEqualTo(200);
        Map<String, Object> data = resp.getData();
        assertThat(data.get("scanned")).isEqualTo(2L);
        assertThat(data.get("removed")).isEqualTo(2L);
        assertThat(data.get("truncated")).isEqualTo(false);
        verify(keyCommands, times(2)).del(any(byte[].class));
    }

    // ============================================================
    //  setTtl()
    // ============================================================

    @Test
    @DisplayName("setTtl() ttlSeconds>0 走 EXPIRE")
    void setTtlPositive() {
        when(keyCommands.expire(any(byte[].class), eq(60L))).thenReturn(true);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(60L);
        Result<Map<String, Object>> resp = service.setTtl("k", 60L);
        assertThat(resp.getData().get("ttl")).isEqualTo(60L);
        assertThat(resp.getData().get("applied")).isEqualTo(true);
        verify(keyCommands).expire(any(byte[].class), eq(60L));
        verify(keyCommands, never()).persist(any(byte[].class));
    }

    @Test
    @DisplayName("setTtl() ttlSeconds<=0 走 PERSIST")
    void setTtlPersist() {
        when(keyCommands.persist(any(byte[].class))).thenReturn(true);
        when(keyCommands.ttl(any(byte[].class))).thenReturn(-1L);
        Result<Map<String, Object>> resp = service.setTtl("k", -1L);
        assertThat(resp.getData().get("ttl")).isEqualTo(-1L);
        verify(keyCommands).persist(any(byte[].class));
        verify(keyCommands, never()).expire(any(byte[].class), anyLong());
    }
}