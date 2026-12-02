package com.yangyun.app.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertiesPropertySource;

public class DotenvEnvironmentPostProcessor implements EnvironmentPostProcessor {

  @Override
  public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
    Path envFile = findEnvFile();
    if (envFile == null) {
      System.err.println("⚠️  未找到 .env 文件");
      return;
    }

    Properties props = new Properties();
    try {
      // 这里可以使用简单的按行读取，或者引入 apache commons-configuration2 等库来加强解析
      Files.readAllLines(envFile).forEach(line -> {
        line = line.trim();
        if (line.isEmpty() || line.startsWith("#"))
          return;
        int eqIndex = line.indexOf('=');
        if (eqIndex > 0) {
          String key = line.substring(0, eqIndex).trim();
          String value = line.substring(eqIndex + 1).trim();
          props.put(key, stripQuotes(value));
        }
      });

      // 将 .env 的配置作为一个高优先级的 PropertySource 注入到 Spring 中
      // 注意：不使用 System.setProperty，避免污染全局
      environment.getPropertySources().addFirst(
          new PropertiesPropertySource("dotenv", props));
      System.out.println("✅ 已加载 .env 文件: " + envFile);
    } catch (IOException e) {
      System.err.println("⚠️  无法加载 .env 文件: " + e.getMessage());
    }
  }

  private Path findEnvFile() {
    // 可以用更灵活的策略，比如当前目录找不到再找上一级
    Path path = Paths.get(".env").toAbsolutePath().normalize();
    if (Files.exists(path) && Files.isReadable(path))
      return path;

    path = Paths.get("../.env").toAbsolutePath().normalize();
    if (Files.exists(path) && Files.isReadable(path))
      return path;

    return null;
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