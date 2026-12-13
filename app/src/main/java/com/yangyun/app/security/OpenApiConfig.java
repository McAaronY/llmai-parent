package com.yangyun.app.security;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Swagger UI / OpenAPI 文档封装。
 *
 * <p>整体说明：
 *
 * <ul>
 *   <li>全局 {@link OpenAPIDefinition} 定义标题/版本/全局 {@code bearerAuth} 安全要求；
 *   <li>{@link #adminApi()} 把 <b>Redis 系统监控</b>（{@code /api/admin/redis/**}）和 <b>Bot
 *       后台管理</b>（{@code /api/bot/admin/**}）连同 {@code /api/admin/**} 统一收口到一个 {@code "admin"} Swagger
 *       分组，Swagger UI 顶部下拉里只看到一个 "后台管理"分组；
 *   <li>{@link #publicApi()} 收录剩余公开/业务接口（认证、文件、Webhook、系统信息等），作为默认 分组，避免被误打到 admin 组里。
 *   <li>{@link #flowableApi()} 额外分组收录工作流管理接口（{@code /api/flowable/**})， 以便在 Swagger UI
 *       中单独查看（Flowable 开关关闭时不注册）。
 * </ul>
 *
 * <p>对应 Controller 上的 {@code @Tag(name=...)} 在 Swagger UI 中 会作为该分组（"后台管理"）下的二级标签展示： {@code Redis
 * 系统监控} / {@code Bot 后台管理} / {@code 通用管理员工具}。
 *
 * <p>分组描述（{@code description}）由 springdoc 的 {@code springdoc.group-configs} 配置提供（见 {@code
 * application.yml}），避免在代码层调用 2.8.x {@code Builder} 上未提供的 {@code description(String)} API。
 */
@Configuration
@OpenAPIDefinition(
    info = @Info(title = "LLM AI API", version = "1.0", description = "LLM AI Agent 服务接口"),
    security = @SecurityRequirement(name = "bearerAuth"))
@SecurityScheme(
    name = "bearerAuth",
    type = SecuritySchemeType.HTTP,
    bearerFormat = "JWT",
    scheme = "bearer")
public class OpenApiConfig {

  /** 后台管理分组：把 Redis 系统监控 + Bot 后台管理 + 管理员通用接口（数据库/Shell） 全部聚合到 Swagger UI 的 "后台管理" 分组下。 */
  @Bean
  public GroupedOpenApi adminApi() {
    return GroupedOpenApi.builder()
        .group("admin")
        .displayName("后台管理")
        .pathsToMatch("/admin/**", "/api/admin/**", "/api/bot/admin/**")
        .build();
  }

  /**
   * 工作流管理分组：收录 Flowable 工作流接口。
   *
   * <p>开关 {@code llmai.flowable.enabled} 为 false（默认）时不注册， 否则 Swagger UI 会多出一个恒为空的「工作流管理」分组。
   */
  @Bean
  @ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
  public GroupedOpenApi flowableApi() {
    return GroupedOpenApi.builder()
        .group("flowable")
        .displayName("工作流管理")
        .pathsToMatch("/api/flowable/**")
        .build();
  }

  /**
   * 企业资源计划分组：收录 ERP 接口。
   *
   * <p>ERP 是 MES 的上游（物料、BOM、供应商、采购入库），分开分组便于对接时按系统区分。
   */
  @Bean
  public GroupedOpenApi erpApi() {
    return GroupedOpenApi.builder()
        .group("erp")
        .displayName("企业资源计划")
        .pathsToMatch("/api/erp/**")
        .build();
  }

  /** 制造执行系统分组：收录 MES 接口。 */
  @Bean
  public GroupedOpenApi mesApi() {
    return GroupedOpenApi.builder()
        .group("mes")
        .displayName("制造执行系统")
        .pathsToMatch("/api/mes/**")
        .build();
  }

  /** 制造执行系统分组：收录 oa 接口。 */
  @Bean
  public GroupedOpenApi oaApi() {
    return GroupedOpenApi.builder()
        .group("oa")
        .displayName("oa管理系统")
        .pathsToMatch("/api/oa/**")
        .build();
  }

  /** 知识库（RAG）分组：检索接口 + 后台管理接口。 */
  @Bean
  public GroupedOpenApi ragApi() {
    return GroupedOpenApi.builder()
        .group("rag")
        .displayName("AI 知识库（RAG）")
        .pathsToMatch("/api/rag/**", "/api/admin/rag/**")
        .build();
  }

  /** 对象存储分组：收录 MinIO/本地文件管理接口（上传/下载/列表/删除/连通性检测）。 */
  @Bean
  public GroupedOpenApi storageApi() {
    return GroupedOpenApi.builder()
        .group("storage")
        .displayName("对象存储")
        .pathsToMatch("/api/storage/**")
        .build();
  }

  /** 制造执行系统分组：收录 oa 接口。 */
  @Bean
  public GroupedOpenApi botApi() {
    return GroupedOpenApi.builder()
        .group("bot")
        .displayName("telegramBot")
        .pathsToMatch("/api/bot/*")
        .build();
  }

  /** 默认分组：除后台管理之外的公开/业务接口。 */
  @Bean
  public GroupedOpenApi publicApi() {
    return GroupedOpenApi.builder()
        .group("public")
        .displayName("公开接口")
        .pathsToExclude(
            "/admin/**",
            "/api/admin/**",
            "/api/bot/admin/**",
            "/api/erp/**",
            "/api/mes/**",
            "/api/oa/**",
            "/api/bot/**",
            "/api/storage/**",
            "/api/rag/**")
        .build();
  }
}
