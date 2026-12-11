package com.yangyun.app.module.mcp;

import com.yangyun.llmai.ai.bootstrap.FinanceAgentBootstrap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 应用启动后从数据库加载 MCP 配置到运行时视图。
 *
 * <p>用 {@link ApplicationRunner} 而非 {@code @PostConstruct}/{@link
 * org.springframework.context.event.ContextRefreshedEvent}： 数据库 Mapper 与 MCP 客户端都已就绪，且此时 {@code
 * McpClientManager} / {@code FinanceAgentBootstrap} 的 {@code @PostConstruct} 已执行过（那时尚无数据库配置），
 * 因此加载完成后必须显式重连 MCP 并重建依赖 MCP 工具的 Agent。
 */
@Component
@Order(1)
public class McpServerConfigLoader implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(McpServerConfigLoader.class);

  private final McpAdminService mcpAdminService;
  private final FinanceAgentBootstrap financeAgentBootstrap;

  public McpServerConfigLoader(
      McpAdminService mcpAdminService, FinanceAgentBootstrap financeAgentBootstrap) {
    this.mcpAdminService = mcpAdminService;
    this.financeAgentBootstrap = financeAgentBootstrap;
  }

  @Override
  public void run(ApplicationArguments args) {
    log.info("=== 开始从数据库加载 MCP 配置 ===");
    // 加载内部会写入运行时配置并重连所有 server
    mcpAdminService.loadDatabaseConfigOnce();
    // 金融 Agent 依赖 MCP 工具，连接完成后重建
    if (financeAgentBootstrap.rebuild()) {
      log.info("✅ MCP 数据库配置加载后 financeAgent 已重建");
    } else {
      log.info("ℹ MCP 数据库配置加载后暂无金融 MCP 工具，financeAgent 未重建");
    }
  }
}
