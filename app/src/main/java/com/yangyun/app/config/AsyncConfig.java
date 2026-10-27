package com.yangyun.app.config;

import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 异步任务配置：用于将耗时的非关键路径操作（数据库落库、语义记忆处理等）移到后台线程，
 * 避免阻塞主线程响应用户请求。
 *
 * <p>核心场景：</p>
 * <ul>
 *   <li>聊天历史落库（{@code ChatHistoryService.saveTurn/saveResume}）</li>
 *   <li>语义记忆处理（{@code SemanticMemoryService.applyReply/recordFallbackRound}）</li>
 *   <li>Redis 记忆追加（{@code AgentMemoryService.append}）</li>
 * </ul>
 */
@Configuration
@EnableAsync
public class AsyncConfig implements AsyncConfigurer {

    /**
     * 通用异步执行器：核心 8 线程，最大 32 线程，队列 1000，拒绝策略 CallerRuns（防止丢任务）。
     */
    @Override
    public Executor getAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("async-io-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }

    /**
     * 异常处理：记录错误日志，不抛出（避免中断主流程）。
     */
    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (ex, method, params) ->
                org.slf4j.LoggerFactory.getLogger(AsyncConfig.class)
                        .error("⚠️ 异步任务异常: method={} params={}", method.getName(), ex.toString(), ex);
    }
}