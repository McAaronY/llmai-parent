package com.yangyun.app.controller;

import com.yangyun.app.module.mcp.McpAdminService;
import com.yangyun.app.module.mcp.McpServerDtos;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * MCP 管理后台接口（对应 {@code /api/admin/mcp/**}，需 ADMIN 角色，见 SecurityConfig）。
 *
 * <p>提供 MCP server 状态查询 + 热重启能力，避免修改 yml 后必须重启应用。 所有响应统一使用 {@link Result}（{@code code}/{@code
 * message}/{@code data}）。
 *
 * <h3>接口清单</h3>
 *
 * <ul>
 *   <li>{@code GET /api/admin/mcp/servers} —— 列出所有配置的 MCP server 与当前状态（apiKey 脱敏）
 *   <li>{@code POST /api/admin/mcp/servers} —— 新增/更新 server 配置（落盘 config/mcp-servers.json 并生效）
 *   <li>{@code DELETE /api/admin/mcp/servers/{name}} —— 删除 server 配置（已连接则先断开）
 *   <li>{@code GET /api/admin/mcp/servers/{name}/tools} —— 列出指定 server 注册的工具
 *   <li>{@code POST /api/admin/mcp/servers/{name}/tools/call} —— 调试调用指定工具（白名单校验）
 *   <li>{@code POST /api/admin/mcp/servers/{name}/reload} —— 重连指定 server
 *   <li>{@code POST /api/admin/mcp/servers/{name}/disconnect} —— 断开指定 server
 *   <li>{@code POST /api/admin/mcp/reload-all} —— 重连所有 server
 * </ul>
 *
 * <h3>安全约束</h3>
 *
 * <ul>
 *   <li>整组接口落在 {@code /api/admin/mcp/**}，由 {@code SecurityConfig} 强制 {@code hasRole("ADMIN")}。
 *   <li>操作会断开/重连 MCP server，会导致对应的工具在 ToolFactory 中短暂不可用 —— 不影响其他 server。
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/mcp")
@RequiredArgsConstructor
@Tag(name = "MCP 系统管理", description = "MCP server 状态查看 / 热重启（需 ADMIN）")
public class McpAdminController {

  private final McpClientManager mcpClientManager;
  private final McpProperties mcpProperties;
  private final McpAdminService mcpAdminService;

  @GetMapping("/servers")
  @Operation(summary = "列出所有 MCP server（apiKey 脱敏）")
  public Result<List<McpServerDtos.McpServerView>> listServers() {
    return mcpAdminService.listServers();
  }

  @PostMapping("/servers")
  @Operation(summary = "新增或更新 MCP server 配置")
  public Result<McpServerDtos.McpServerView> saveServer(
      @Valid @RequestBody McpServerDtos.McpServerSaveRequest request) {
    return mcpAdminService.save(request);
  }

  @DeleteMapping("/servers/{name}")
  @Operation(summary = "删除 MCP server 配置（已连接先断开）")
  public Result<Map<String, Object>> deleteServer(@PathVariable String name) {
    return mcpAdminService.delete(name);
  }

  @PostMapping("/servers/{name}/tools/call")
  @Operation(summary = "调试调用指定 MCP 工具（仅允许该 server 已注册的工具）")
  public Result<McpServerDtos.McpToolCallResponse> callTool(
      @PathVariable String name, @Valid @RequestBody McpServerDtos.McpToolCallRequest request) {
    return mcpAdminService.callTool(name, request);
  }

  @GetMapping("/servers/{name}/tools")
  @Operation(summary = "列出指定 server 注册的工具")
  public Result<List<String>> listTools(@PathVariable String name) {
    if (!mcpProperties.getMcpServers().containsKey(name)) {
      return Resp.err(404, "未配置的 MCP server: " + name);
    }
    return Resp.ok(new ArrayList<>(mcpClientManager.toolsOf(name)));
  }

  @PostMapping("/servers/{name}/reload")
  @Operation(summary = "重连指定 MCP server")
  public Result<Map<String, Object>> reload(@PathVariable String name) {
    try {
      mcpClientManager.reload(name);
      Map<String, Object> data = new LinkedHashMap<>();
      data.put("server", name);
      data.put("connected", mcpClientManager.activeServers().contains(name));
      data.put("toolCount", mcpClientManager.toolsOf(name).size());
      return Resp.ok(data);
    } catch (IllegalArgumentException e) {
      return Resp.err(404, e.getMessage());
    } catch (Exception e) {
      log.error("❌ MCP [{}] reload 失败", name, e);
      return Resp.err(500, "reload 失败: " + e.getMessage());
    }
  }

  @PostMapping("/servers/{name}/disconnect")
  @Operation(summary = "断开指定 MCP server")
  public Result<Map<String, Object>> disconnect(@PathVariable String name) {
    try {
      mcpClientManager.disconnect(name);
      Map<String, Object> data = new LinkedHashMap<>();
      data.put("server", name);
      data.put("connected", mcpClientManager.activeServers().contains(name));
      return Resp.ok(data);
    } catch (Exception e) {
      log.error("❌ MCP [{}] disconnect 失败", name, e);
      return Resp.err(500, "disconnect 失败: " + e.getMessage());
    }
  }

  @PostMapping("/reload-all")
  @Operation(summary = "重连所有 MCP server")
  public Result<Map<String, Object>> reloadAll() {
    mcpClientManager.reloadAll();
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("connected", new ArrayList<>(mcpClientManager.activeServers()));
    return Resp.ok(data);
  }
}
