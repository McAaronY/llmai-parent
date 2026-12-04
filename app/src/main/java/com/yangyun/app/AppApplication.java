package com.yangyun.app;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** 显式导入所有 AI Agent 模块的自动配置。 */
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
  com.yangyun.llmai.rag.config.RagAutoConfiguration.class
})
public class AppApplication {

  public static void main(String[] args) {
    SpringApplication.run(AppApplication.class, args);
  }
}
