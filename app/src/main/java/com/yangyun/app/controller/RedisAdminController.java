package com.yangyun.app.controller;

import com.yangyun.app.module.redis.RedisAdminService;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Redis 管理后台接口（对应 {@code /api/admin/redis/**}，需 ADMIN 角色，见 SecurityConfig）。
 *
 * <p>提供 Redis 实例监控 + 键浏览/编辑能力，所有响应统一使用 {@link Result}
 * （{@code code}/{@code message}/{@code data}），业务字段放在 {@code data} 下。</p>
 *
 * <h3>接口清单</h3>
 * <ul>
 *   <li>{@code GET  /api/admin/redis/info}                —— Redis 实例信息（内存/版本/客户端/键空间）</li>
 *   <li>{@code GET  /api/admin/redis/keyspace}            —— 按 db 维度的键空间摘要</li>
 *   <li>{@code GET  /api/admin/redis/clients}             —— 当前连接客户端列表</li>
 *   <li>{@code GET  /api/admin/redis/keys}                —— 扫描键（SCAN，支持模式匹配）</li>
 *   <li>{@code GET  /api/admin/redis/keys/{key}}          —— 读取键（含类型/TTL/值）</li>
 *   <li>{@code POST /api/admin/redis/keys}                —— 创建/修改 String 类型键（支持 TTL）</li>
 *   <li>{@code POST /api/admin/redis/keys/{key}/ttl}      —— 修改键的 TTL</li>
 *   <li>{@code DELETE /api/admin/redis/keys/{key}}        —— 删除单个键</li>
 *   <li>{@code DELETE /api/admin/redis/keys}              —— 按模式批量删除（禁止 '*' 通配）</li>
 * </ul>
 *
 * <h3>安全约束</h3>
 * <ul>
 *   <li>整组接口落在 {@code /api/admin/redis/**}，由 {@code SecurityConfig} 强制 {@code hasRole("ADMIN")}。</li>
 *   <li>批量删除接口禁止 {@code pattern='*'}，防止误删整库。</li>
 *   <li>批量删除单次最多删除 {@code 1000} 条，超出截断（避免误操作不可挽回）。</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/redis")
@RequiredArgsConstructor
@Tag(name = "Redis 系统监控", description = "Redis 实例信息 / 键空间 / 客户端 / 键浏览与编辑（需 ADMIN）")
public class RedisAdminController {

    private final RedisAdminService redisAdminService;

    // ==================== 实例信息 ====================

    @GetMapping("/info")
    @Operation(summary = "Redis 实例信息（server/memory/clients/stats/keyspace + dbSize）")
    public Result<Map<String, Object>> info() {
        return redisAdminService.info();
    }

    @GetMapping("/keyspace")
    @Operation(summary = "按 db 维度的键空间摘要")
    public Result<List<Map<String, Object>>> keyspace() {
        return redisAdminService.keyspaceSummary();
    }

    @GetMapping("/clients")
    @Operation(summary = "当前已连接的客户端列表（排查连接泄漏）")
    public Result<List<Map<String, Object>>> clients() {
        return redisAdminService.clientList();
    }

    // ==================== 键浏览 ====================

    @GetMapping("/keys")
    @Operation(summary = "扫描键列表（SCAN，pattern/cursor/count/pageSize）")
    public Result<Map<String, Object>> keys(
            @RequestParam(value = "pattern", required = false, defaultValue = "*") String pattern,
            @RequestParam(value = "cursor", required = false, defaultValue = "0") String cursor,
            @RequestParam(value = "count", required = false, defaultValue = "200") long count,
            @RequestParam(value = "pageSize", required = false, defaultValue = "200") int pageSize) {
        return redisAdminService.scanKeys(pattern, cursor, count, pageSize);
    }

    @GetMapping("/keys/{key}")
    @Operation(summary = "读取键的当前值（含类型/TTL）")
    public Result<Map<String, Object>> getKey(@PathVariable("key") String key) {
        return redisAdminService.getKey(key);
    }

    // ==================== 键写入 ====================

    public record SetStringRequest(@NotBlank(message = "key 必填") String key,
                                   @NotBlank(message = "value 必填") String value,
                                   Long ttlSeconds) {
    }

    @PostMapping("/keys")
    @Operation(summary = "创建/修改 String 键（key 已存在则覆盖，可选 TTL 秒）")
    public Result<Map<String, Object>> setString(@Valid @RequestBody SetStringRequest req) {
        return redisAdminService.setString(req.key(), req.value(), req.ttlSeconds());
    }

    public record SetTtlRequest(Long ttlSeconds) {
    }

    @PostMapping("/keys/{key}/ttl")
    @Operation(summary = "修改键 TTL（ttlSeconds<=0 表示清除 TTL / 持久化）")
    public Result<Map<String, Object>> setTtl(@PathVariable("key") String key,
                                              @Valid @RequestBody SetTtlRequest req) {
        long ttl = req.ttlSeconds() == null ? -1L : req.ttlSeconds();
        return redisAdminService.setTtl(key, ttl);
    }

    // ==================== 键删除 ====================

    @DeleteMapping("/keys/{key}")
    @Operation(summary = "删除单个键（不存在返回 removed=false）")
    public Result<Map<String, Object>> deleteKey(@PathVariable("key") String key) {
        return redisAdminService.deleteKey(key);
    }

    @DeleteMapping("/keys")
    @Operation(summary = "按模式批量删除（SCAN+DEL，禁止 '*'，单次最多删 1000 条）")
    public Result<Map<String, Object>> deleteByPattern(@RequestParam("pattern") String pattern) {
        return redisAdminService.deleteByPattern(pattern);
    }
}