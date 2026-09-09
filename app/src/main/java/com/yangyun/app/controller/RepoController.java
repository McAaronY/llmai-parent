package com.yangyun.app.controller;

import com.yangyun.llmai.git.GitService;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 仓库接口（对应 Go 路由表 §14：POST /api/repo/save、GET /api/repo/refresh）。
 *
 * <p>所有响应统一为 {@link Result}（{@code code}/{@code message}/{@code data}），
 * Git 命令执行结果放在 {@code data.output}。</p>
 */
@RestController
@RequestMapping("/api/repo")
@RequiredArgsConstructor
@Tag(name = "Git 仓库", description = "保存推送 / 强制刷新")
public class RepoController {

    private final GitService gitService;

    public record SaveRequest(String message) {
    }

    @PostMapping("/save")
    @Operation(summary = "提交并推送仓库")
    public Result<Map<String, Object>> save(@RequestBody(required = false) SaveRequest body) {
        try {
            String output = gitService.save(body == null ? null : body.message());
            return Resp.ok(Map.of("output", output));
        } catch (Exception e) {
            return Resp.err(400, e.getMessage());
        }
    }

    @GetMapping("/refresh")
    @Operation(summary = "强制刷新本地仓库")
    public Result<Map<String, Object>> refresh() {
        try {
            String output = gitService.refresh();
            return Resp.ok(Map.of("output", output));
        } catch (Exception e) {
            return Resp.err(400, e.getMessage());
        }
    }
}
