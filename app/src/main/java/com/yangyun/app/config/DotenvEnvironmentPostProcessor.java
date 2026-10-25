package com.yangyun.app.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Properties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.FileSystemResource;
import org.springframework.util.StringUtils;

/**
 * 加载项目根目录的 .env 文件，将环境变量注入 Spring Environment。
 *
 * <p>Spring Boot 的 {@code config.import: "optional:file:.env[.properties]"} 无法解析标准
 * dotenv 格式（KEY=VALUE），因此通过 EnvironmentPostProcessor 在属性占位符解析之前提前加载。</p>
 *
 * <p>加载顺序：先于所有 YAML/properties 文件，确保 ${JWT_SECRET} 等占位符能正确解析。</p>
 */
public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final String ENV_FILE_NAME = ".env";
    private static final int PROPERTY_SOURCE_ORDER = Integer.MAX_VALUE - 100; // 高优先级，但低于系统属性

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Path envFile = findEnvFile();
        if (envFile == null) {
            return;
        }

        Properties props = loadEnvFile(envFile);
        if (props.isEmpty()) {
            return;
        }

        // Properties → Map<String, Object> 转换
        Map<String, Object> mapProps = new java.util.HashMap<>();
        for (String name : props.stringPropertyNames()) {
            mapProps.put(name, props.getProperty(name));
        }
        MapPropertySource propertySource = new MapPropertySource("dotenv", mapProps);
        MutablePropertySources propertySources = environment.getPropertySources();

        // 插入到 spring boot 默认源之后，系统属性之前
        if (propertySources.contains("springBootProperties")) {
            propertySources.addAfter("springBootProperties", propertySource);
        } else {
            propertySources.addLast(propertySource);
        }
    }

    /**
     * 查找 .env 文件：优先项目根目录，其次当前工作目录。
     */
    private Path findEnvFile() {
        // 尝试多个位置
        String[] candidates = {
            "../.env",           // 从 app/ 目录往上
            "./.env",            // 当前目录
            System.getenv("APP_ENV_FILE") != null ? System.getenv("APP_ENV_FILE") : null
        };

        for (String candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            Path path = Paths.get(candidate).toAbsolutePath().normalize();
            if (Files.exists(path) && Files.isReadable(path)) {
                return path;
            }
        }
        return null;
    }

    /**
     * 解析 .env 文件为 Properties 对象。
     * 支持 KEY=VALUE、# 注释、空行、引号值。
     */
    private Properties loadEnvFile(Path path) {
        Properties props = new Properties();
        try (InputStream is = Files.newInputStream(path)) {
            java.util.Scanner scanner = new java.util.Scanner(is, "UTF-8");
            while (scanner.hasNextLine()) {
                String line = scanner.nextLine().trim();
                // 跳过空行和注释
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                // 解析 KEY=VALUE
                int eqIndex = line.indexOf('=');
                if (eqIndex <= 0) {
                    continue;
                }
                String key = line.substring(0, eqIndex).trim();
                String value = line.substring(eqIndex + 1).trim();
                // 去除引号
                value = stripQuotes(value);
                props.put(key, value);
            }
        } catch (IOException e) {
            System.err.println("⚠️  无法加载 .env 文件: " + path + " - " + e.getMessage());
        }
        return props;
    }

    private String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
