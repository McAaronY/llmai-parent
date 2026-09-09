package com.yangyun.app.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.common.db.entity.UserEntity;
import com.yangyun.llmai.common.db.mapper.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 管理员接口（对应 Go /api/admin/**：checkDB / sql / system-cmd）。
 *
 * <p>所有响应统一使用 {@link Result}（参见 {@link Resp}）：成功时
 * 业务字段放在 {@code data} 下，错误时通过 {@link Resp#err(int, String)} 表达。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "通用管理员工具", description = "用户列表 / 只读 SELECT / Shell 命令执行（需 ADMIN）")
public class SysAdminController {

    private final UserMapper userMapper;
    private final JdbcTemplate jdbcTemplate;

    // ==================== GET /api/admin/checkDB ====================

    @GetMapping("/checkDB")
    @Operation(summary = "用户列表（不含密码）")
    public Result<List<UserEntity>> checkDB() {
        List<UserEntity> users = userMapper.selectList(
                new LambdaQueryWrapper<UserEntity>().select(UserEntity::getId, UserEntity::getUsername,
                        UserEntity::getRole));
        return Resp.ok(users);
    }

    // ==================== GET /api/admin/sql ====================

    @GetMapping("/sql")
    @Operation(summary = "只读 SELECT 执行器")
    public Result<List<Map<String, Object>>> sql(@RequestParam("sql") String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase();
        if (!s.startsWith("select")) {
            return Resp.err(400, "仅支持 SELECT 只读查询");
        }
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(raw);
            rows.forEach(SysAdminController::normalizeRow);
            return Resp.ok(rows);
        } catch (DataAccessException e) {
            return Resp.err(400, e.getMessage());
        }
    }

    /** nil → null；byte[] → string。 */
    private static void normalizeRow(Map<String, Object> row) {
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getValue() instanceof byte[] bytes) {
                e.setValue(new String(bytes, StandardCharsets.UTF_8));
            }
        }
    }

    // ==================== POST /api/admin/system-cmd ====================

    public record CmdRequest(@NotBlank(message = "cmd 必填") String cmd) {
    }

    @PostMapping("/system-cmd")
    @Operation(summary = "Shell 命令执行（先 bash 后 sh 降级）")
    public Result<Map<String, Object>> systemCmd(@Valid @RequestBody CmdRequest req) {
        String cmd = req.cmd();
        if (cmd.isBlank()) {
            return Resp.err(400, "cmd 不能为空");
        }
        CmdOutcome bash = exec("/bin/bash", cmd);
        if (bash.success()) {
            return Resp.ok(Map.of("output", bash.output()));
        }
        CmdOutcome sh = exec("/bin/sh", cmd);
        if (sh.success()) {
            return Resp.ok(Map.of("output", sh.output()));
        }
        return Resp.err(400, sh.output());
    }

    /**
     * 子命令执行结果（私有小类，不暴露给 HTTP，避免和 {@link Result} 混淆）。
     */
    private record CmdOutcome(boolean success, String output) {
    }

    private CmdOutcome exec(String shell, String cmd) {
        try {
            Process p = new ProcessBuilder(shell, "-c", cmd)
                    .redirectErrorStream(true) // 合并 stdout/stderr
                    .start();
            boolean finished = p.waitFor(60, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return new CmdOutcome(false, "命令执行超时");
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(bos);
            }
            String out = bos.toString(StandardCharsets.UTF_8);
            return new CmdOutcome(p.exitValue() == 0, out);
        } catch (Exception e) {
            return new CmdOutcome(false, e.getMessage());
        }
    }
}
