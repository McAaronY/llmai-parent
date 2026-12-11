package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * MCP server 配置表 mcp_servers。
 *
 * <p>用户新增的 MCP 配置统一存本表，不再写 config/mcp-servers.json。{@code apiKeyCipher} 存 AES 密文，
 * 明文禁止入库；列表/详情出参只回显是否配置与脱敏值。
 */
@Data
@TableName("mcp_servers")
public class McpServerEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** server 名（工具名前缀） */
  private String name;

  /** 是否启用：1 启用 / 0 停用 */
  private Boolean enabled;

  /** 传输类型：http / stdio */
  private String transportType;

  /** Streamable HTTP 端点 */
  private String url;

  /** stdio 启动命令 */
  private String command;

  /** stdio 启动参数（JSON 数组文本） */
  private String argsJson;

  /** stdio 环境变量（JSON 对象文本） */
  private String envJson;

  /** API Key 密文（AesCipher 加密） */
  private String apiKeyCipher;

  /** 自定义认证头名 */
  private String authHeader;

  /** 认证头值前缀（空串 = 不加前缀） */
  private String authPrefix;

  /** 允许使用的 Agent 名（JSON 数组文本，空 = 全局可用） */
  private String allowedAgentsJson;

  /** 请求超时（毫秒） */
  private Integer requestTimeoutMs;

  /** 连接超时（毫秒） */
  private Integer connectTimeoutMs;

  private Date createdAt;

  private Date updatedAt;

  /** 逻辑删除：0 正常 / 1 已删除 */
  private Integer deleted;
}
