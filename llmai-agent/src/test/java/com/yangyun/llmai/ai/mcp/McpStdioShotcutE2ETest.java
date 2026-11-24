package com.yangyun.llmai.ai.mcp;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * shotcut-mcp 真实产出验证（建项目 → 加片段 → 渲染），走的是生产同一套 {@link McpClientManager} + {@link ToolFactory}
 * 链路，而不是直接调 Python。
 *
 * <p>默认跳过，需要以下环境变量全部提供才跑：
 *
 * <ul>
 *   <li>{@code SHOTCUT_MCP_E2E=1} —— 总开关
 *   <li>{@code SHOTCUT_MCP_COMMAND} —— uvx 绝对路径
 *   <li>{@code SHOTCUT_MELT_BIN} / {@code SHOTCUT_FFPROBE_BIN} —— Shotcut 自带的 melt/ffprobe 绝对路径
 *   <li>{@code SHOTCUT_MCP_WORKDIR} —— .mlt 项目保存目录（可写）
 *   <li>{@code SHOTCUT_E2E_CLIP} —— 已有的测试视频（含音轨更佳）
 *   <li>{@code SHOTCUT_E2E_OUT} —— 渲染输出 mp4 路径（父目录需存在）
 * </ul>
 */
class McpStdioShotcutE2ETest {

  private final ObjectMapper om = new ObjectMapper();

  @Test
  @EnabledIfEnvironmentVariable(named = "SHOTCUT_MCP_E2E", matches = "1")
  void create_project_and_render_should_produce_mp4() throws Exception {
    String command = System.getenv("SHOTCUT_MCP_COMMAND");
    String melt = System.getenv("SHOTCUT_MELT_BIN");
    String ffprobe = System.getenv("SHOTCUT_FFPROBE_BIN");
    String workdir = System.getenv("SHOTCUT_MCP_WORKDIR");
    String clip = System.getenv("SHOTCUT_E2E_CLIP");
    String outPath = System.getenv("SHOTCUT_E2E_OUT");
    assumeTrue(
        command != null
            && melt != null
            && ffprobe != null
            && workdir != null
            && clip != null
            && outPath != null,
        "缺少 SHOTCUT_* 环境变量，跳过真实产出验证");

    Files.createDirectories(Path.of(workdir));
    Files.deleteIfExists(Path.of(outPath));

    ToolFactory toolFactory = new ToolFactory(om);
    McpProperties props = new McpProperties();

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_STDIO);
    cfg.setCommand(command);
    cfg.setArgs(List.of("--with", "cryptography<50", "shotcut-mcp"));
    cfg.setRequestTimeoutMs(600000); // 渲染类工具耗时长
    Map<String, String> env = new LinkedHashMap<>();
    env.put("MELT_BIN", melt);
    env.put("FFPROBE_BIN", ffprobe);
    env.put("SHOTCUT_MCP_WORKDIR", workdir);
    cfg.setEnv(env);
    props.getMcpServers().put("shotcut", cfg);

    McpClientManager manager = new McpClientManager(props, toolFactory);
    try {
      manager.init();
      assertTrue(manager.activeServers().contains("shotcut"), "shotcut 应已通过 stdio 连上");

      String project = "e2e-java-" + System.currentTimeMillis();
      String created =
          toolFactory.invoke(
              "shotcut__create_project",
              om.writeValueAsString(
                  Map.of("name", project, "width", 640, "height", 360, "fps", 30)));
      assertTrue(created.contains("project_path"), "create_project 应返回 project_path: " + created);

      String added =
          toolFactory.invoke(
              "shotcut__add_clip",
              om.writeValueAsString(Map.of("project_name", project, "clip_path", clip)));
      assertTrue(added.contains("producer_id"), "add_clip 应返回 producer_id: " + added);
      assertFalse(added.contains("\"error\""), "add_clip 不应报错: " + added);

      String rendered =
          toolFactory.invoke(
              "shotcut__render",
              om.writeValueAsString(
                  Map.of(
                      "project_name", project, "output_path", outPath, "preset", "mp4-project")));
      assertFalse(rendered.contains("\"error\""), "render 不应报错: " + rendered);

      File out = new File(outPath);
      assertTrue(out.exists(), "渲染输出应存在: " + outPath);
      assertTrue(out.length() > 0, "渲染输出不应为空");
      assertTrue(out.toPath().toString().endsWith(".mp4"));

      System.out.println(
          "✅ shotcut 真实产出: " + out.getAbsolutePath() + " (" + out.length() + " bytes)");
      System.out.println("   render 返回: " + rendered);
    } finally {
      manager.shutdown();
    }
  }
}
