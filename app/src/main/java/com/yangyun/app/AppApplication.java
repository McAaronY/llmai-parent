package com.yangyun.app;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * 显式导入所有 AI Agent 模块的自动配置。
 */
@SpringBootApplication(scanBasePackages = "com.yangyun")
@MapperScan(basePackages = {"com.yangyun.llmai.common.db.mapper"})
@Import({
    com.yangyun.llmai.ai.permission.PermissionAutoConfiguration.class,
    com.yangyun.llmai.ai.hook.HookAutoConfiguration.class,
    com.yangyun.llmai.ai.todo.TodoAutoConfiguration.class,
    com.yangyun.llmai.ai.context.ContextCompactAutoConfiguration.class,
    com.yangyun.llmai.ai.subagent.SubagentAutoConfiguration.class,
    com.yangyun.llmai.ai.task.TaskAutoConfiguration.class,
    com.yangyun.llmai.ai.background.BackgroundAutoConfiguration.class,
    com.yangyun.llmai.ai.cron.CronAutoConfiguration.class,
    com.yangyun.llmai.ai.team.TeamAutoConfiguration.class,
    com.yangyun.llmai.ai.goal.GoalAutoConfiguration.class,
    com.yangyun.llmai.ai.goal.GoalJudge.class,
    com.yangyun.llmai.ai.goal.GoalProperties.class
})
public class AppApplication {

    public static void main(String[] args) {
        loadEnvFile();
        SpringApplication.run(AppApplication.class, args);
    }

    /**
     * 加载项目根目录的 .env 文件，将变量注入系统属性。
     * 必须在 SpringApplication.run() 之前调用，以确保属性占位符正确解析。
     */
    private static void loadEnvFile() {
        Path envFile = findEnvFile();
        if (envFile == null) {
            System.err.println("⚠️  未找到 .env 文件，请确保在项目根目录存在 .env 文件");
            return;
        }

        java.util.Properties props = new java.util.Properties();
        try (InputStream is = Files.newInputStream(envFile)) {
            java.util.Scanner scanner = new java.util.Scanner(is, "UTF-8");
            while (scanner.hasNextLine()) {
                String line = scanner.nextLine().trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eqIndex = line.indexOf('=');
                if (eqIndex <= 0) {
                    continue;
                }
                String key = line.substring(0, eqIndex).trim();
                String value = line.substring(eqIndex + 1).trim();
                value = stripQuotes(value);
                props.put(key, value);
                // 同时设置为系统属性，确保 ${KEY} 占位符可解析
                System.setProperty(key, value);
            }
            System.out.println("✅ 已加载 .env 文件: " + envFile + "，共 " + props.size() + " 个变量");
        } catch (IOException e) {
            System.err.println("⚠️  无法加载 .env 文件: " + envFile + " - " + e.getMessage());
        }
    }

    private static Path findEnvFile() {
        // 尝试从当前工作目录和父目录查找
        String[] candidates = {
            ".env",           // 当前工作目录
            "../.env",        // app 模块的上级（项目根）
        };
        for (String candidate : candidates) {
            Path path = Paths.get(candidate).toAbsolutePath().normalize();
            if (Files.exists(path) && Files.isReadable(path)) {
                return path;
            }
        }
        return null;
    }

    private static String stripQuotes(String value) {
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
