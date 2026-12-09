package com.yangyun.app.module.mcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 应用启动完成后加载 MCP 配置文件。
 *
 * <p>放在 {@link ContextRefreshedEvent} 而不是 {@code @PostConstruct}：此时所有 Bean（含 MCP 客户端管理器）
 * 都已初始化完毕，可以安全地按配置重连。加载逻辑幂等，重复事件不会重复合并。
 */
@Component
public class McpServerConfigLoader {

  private static final Logger log = LoggerFactory.getLogger(McpServerConfigLoader.class);

  private final McpAdminService mcpAdminService;

  public McpServerConfigLoader(McpAdminService mcpAdminService) {
    this.mcpAdminService = mcpAdminService;
  }

  /** 容器刷新完成后合并配置文件并重连 MCP server。 */
  @EventListener(ContextRefreshedEvent.class)
  public void onContextRefreshed(ContextRefreshedEvent event) {
    log.debug("容器刷新完成，开始加载 MCP 配置文件");
    mcpAdminService.loadFileConfigOnce();
  }
}
