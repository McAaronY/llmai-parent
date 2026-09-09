package com.yangyun.app.controller;

import com.yangyun.app.module.redis.RedisAdminService;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisAdminController} 单元测试。
 *
 * <p>关注点：Controller 是否正确透传 {@link RedisAdminService}，
 * 以及对非法参数抛出 {@link BusinessException}。鉴权由 SecurityConfig 在 web 层强制，
 * 这里通过 SecurityContextHolder 模拟登录态、不模拟 ADMIN 角色。</p>
 */
@ExtendWith(MockitoExtension.class)
class RedisAdminControllerTest {

    @Mock
    private RedisAdminService redisAdminService;

    @InjectMocks
    private RedisAdminController controller;

    @BeforeEach
    void setUp() {
        // 默认匿名（无 ADMIN 角色）—— 用例按需覆盖
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymous",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
    }

    @Test
    @DisplayName("info() 透传 Service 返回值")
    void infoPassThrough() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dbSize", 10L);
        when(redisAdminService.info()).thenReturn(Resp.ok(data));
        Result<Map<String, Object>> resp = controller.info();
        assertThat(resp.getCode()).isEqualTo(200);
        assertThat(resp.getData()).containsEntry("dbSize", 10L);
    }

    @Test
    @DisplayName("keys() 默认参数：pattern='*', cursor='0', count=200, pageSize=200")
    void keysDefaults() {
        Map<String, Object> data = Map.of("keys", List.of(), "cursor", "0", "scanned", 0L, "hasMore", false);
        when(redisAdminService.scanKeys(eq("*"), eq("0"), eq(200L), eq(200))).thenReturn(Resp.ok(data));

        Result<Map<String, Object>> resp = controller.keys("*", "0", 200L, 200);

        assertThat(resp.getCode()).isEqualTo(200);
        verify(redisAdminService).scanKeys("*", "0", 200L, 200);
    }

    @Test
    @DisplayName("keys() 自定义参数透传")
    void keysCustom() {
        Map<String, Object> data = Map.of("keys", List.of(), "cursor", "17", "scanned", 1L, "hasMore", true);
        when(redisAdminService.scanKeys(eq("user:*"), eq("17"), eq(500L), eq(50))).thenReturn(Resp.ok(data));

        Result<Map<String, Object>> resp = controller.keys("user:*", "17", 500L, 50);

        assertThat(resp.getData()).containsEntry("cursor", "17");
        verify(redisAdminService).scanKeys("user:*", "17", 500L, 50);
    }

    @Test
    @DisplayName("getKey() 路径变量 key 直接透传")
    void getKeyPassThrough() {
        Map<String, Object> data = Map.of("key", "k1", "type", "string", "value", "v");
        when(redisAdminService.getKey("k1")).thenReturn(Resp.ok(data));
        Result<Map<String, Object>> resp = controller.getKey("k1");
        assertThat(resp.getData()).containsEntry("value", "v");
    }

    @Test
    @DisplayName("getKey() Service 抛 BusinessException → Controller 透传（全局异常处理器统一转 JSON）")
    void getKeyThrowsPropagates() {
        when(redisAdminService.getKey(any())).thenThrow(BusinessException.badRequest("key 不能为空"));
        assertThatThrownBy(() -> controller.getKey(""))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getCode()).isEqualTo(400));
    }

    @Test
    @DisplayName("setString() 请求体字段正确映射")
    void setStringRequestBodyMapping() {
        var req = new RedisAdminController.SetStringRequest("k1", "v1", 60L);
        Map<String, Object> data = Map.of("key", "k1", "ttl", 60L, "length", 2);
        when(redisAdminService.setString("k1", "v1", 60L)).thenReturn(Resp.ok(data));

        Result<Map<String, Object>> resp = controller.setString(req);

        assertThat(resp.getData()).containsEntry("length", 2);
        verify(redisAdminService).setString("k1", "v1", 60L);
    }

    @Test
    @DisplayName("setString() 缺 key/value 时 Service 抛 400（@Valid 也会触发，这里验证 Service 路径）")
    void setStringMissingKey() {
        when(redisAdminService.setString(eq(""), any(), any()))
                .thenThrow(BusinessException.badRequest("key 不能为空"));
        var req = new RedisAdminController.SetStringRequest("", "v", null);
        assertThatThrownBy(() -> controller.setString(req))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("setTtl() ttlSeconds=null 时 Controller 走 -1L")
    void setTtlNullMapsToMinusOne() {
        Map<String, Object> data = Map.of("key", "k", "ttl", -1L, "applied", true);
        when(redisAdminService.setTtl("k", -1L)).thenReturn(Resp.ok(data));

        var req = new RedisAdminController.SetTtlRequest(null);
        Result<Map<String, Object>> resp = controller.setTtl("k", req);

        assertThat(resp.getData()).containsEntry("ttl", -1L);
        verify(redisAdminService).setTtl("k", -1L);
    }

    @Test
    @DisplayName("setTtl() ttlSeconds=0 也走 PERSIST 路径（<=0 都视为持久化）")
    void setTtlZeroMapsToPersist() {
        Map<String, Object> data = Map.of("key", "k", "ttl", -1L, "applied", true);
        when(redisAdminService.setTtl("k", 0L)).thenReturn(Resp.ok(data));

        var req = new RedisAdminController.SetTtlRequest(0L);
        Result<Map<String, Object>> resp = controller.setTtl("k", req);

        assertThat(resp.getCode()).isEqualTo(200);
        verify(redisAdminService).setTtl("k", 0L);
    }

    @Test
    @DisplayName("deleteKey() 透传 key")
    void deleteKeyPassThrough() {
        Map<String, Object> data = Map.of("key", "k1", "removed", true);
        when(redisAdminService.deleteKey("k1")).thenReturn(Resp.ok(data));
        Result<Map<String, Object>> resp = controller.deleteKey("k1");
        assertThat(resp.getData()).containsEntry("removed", true);
    }

    @Test
    @DisplayName("deleteByPattern() 透传 pattern（Service 内部禁止 '*'）")
    void deleteByPatternPassThrough() {
        Map<String, Object> data = Map.of("pattern", "llm:*", "scanned", 0L, "removed", 0L, "truncated", false);
        when(redisAdminService.deleteByPattern("llm:*")).thenReturn(Resp.ok(data));
        Result<Map<String, Object>> resp = controller.deleteByPattern("llm:*");
        assertThat(resp.getData()).containsEntry("pattern", "llm:*");
    }
}