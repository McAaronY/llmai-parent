# 项目技术架构与部署可行性评估文档

## 一、项目技术栈概览

本项目基于主流 Java 后端技术体系构建，采用模块化开发模式，通过 Maven 进行依赖管理与打包，核心技术选型如下：

| 分类 | 技术/组件 | 说明 |
|------|-----------|------|
| 基础环境 | JDK 17 | 长期支持版本，支持模块化与性能优化 |
| 核心框架 | Spring Boot 4.1.0 | 新一代 Spring Boot 版本，基于 Spring Framework 7 |
| ORM 框架 | MyBatis-Plus | 增强版 MyBatis，简化数据库操作 |
| 实时通信 | Spring Boot WebSocket | 支持双向实时通信 |
| 安全框架 | Spring Boot Starter Security | 提供认证与授权能力 |
| 工具库 | Lombok | 减少样板代码 |
| 缓存 | Redis | 高性能键值缓存（**外部独立部署**） |
| 数据库 | MySQL | 关系型数据库（**外部独立部署**） |
| 系统监控 | OSHI 7.6.0 | 获取服务器 CPU、内存、磁盘等硬件信息 |

## 二、打包与工程结构

- **打包工具**：Maven，负责依赖管理、编译、测试与打包。
- **工程模式**：模块化开发，按业务或功能拆分为多个子模块，便于维护与扩展。

### 其他依赖如下

```xml

     <!--获取系统信息-->
     <dependency>
      <groupId>com.github.oshi</groupId>
      <artifactId>oshi-parent</artifactId>
      <version>7.6.0</version>
      <type>pom</type>
    </dependency>

```

### 启动参数
### JVM 参数调优（关键）

启动时严格限制内存，建议配置如下：

```bash
java -Xms256m -Xmx512m \
     -XX:MetaspaceSize=64m \
     -XX:MaxMetaspaceSize=128m \
     -XX:+UseG1GC \
     -jar app.jar
```

### 注意事项
以为服务器自由1CPU和1G内存,需要查询这个项目在否可以正常运行