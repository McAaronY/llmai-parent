package com.yangyun.app.module.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 流式对话与异步长任务的配置。
 *
 * <p>为什么这些参数要做成配置：不同部署环境的模型速度差一个数量级， 出图类任务本机能 40 秒、走远端可能要 3 分钟；线程池给多了会把数据库连接打满，
 * 给少了长任务排队。写死在代码里每次调整都要重新发版。
 *
 * <p>对应配置前缀 {@code llmai.chat}，示例见 {@code application.yml}。
 */
@ConfigurationProperties(prefix = "llmai.chat")
public class ChatTaskProperties {

  /** SSE 流式对话配置 */
  private Stream stream = new Stream();

  /** 异步长任务配置 */
  private AsyncTask asyncTask = new AsyncTask();

  public Stream getStream() {
    return stream;
  }

  public void setStream(Stream stream) {
    this.stream = stream;
  }

  public AsyncTask getAsyncTask() {
    return asyncTask;
  }

  public void setAsyncTask(AsyncTask asyncTask) {
    this.asyncTask = asyncTask;
  }

  /**
   * SSE 流式对话参数。
   *
   * <p>超时给到 10 分钟：这是「连接最长保持多久」，不是「任务最长跑多久」—— 任务再长也应通过异步任务接口走，SSE 只负责让进度可见。
   */
  public static class Stream {

    /** SSE 连接超时（毫秒），默认 10 分钟 */
    private long timeoutMs = 600_000L;

    /** 推送事件的线程数：每个进行中的流式对话占一个线程 */
    private int workerThreads = 16;

    public long getTimeoutMs() {
      return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
      this.timeoutMs = timeoutMs;
    }

    public int getWorkerThreads() {
      return workerThreads;
    }

    public void setWorkerThreads(int workerThreads) {
      this.workerThreads = workerThreads;
    }
  }

  /**
   * 异步长任务参数。
   *
   * <p>异步任务专门用于「比 SSE 还长」的场景（批量出图、多轮改写）：提交后立刻返回 taskId， 前端轮询取结果，彻底摆脱 HTTP 请求时长限制。
   */
  public static class AsyncTask {

    /** 任务状态与结果的 Redis 保留时长（分钟），默认 30 分钟；到期后任务查不到 */
    private long ttlMinutes = 30L;

    /** 执行线程数：长任务很吃时间不吃 CPU，给太少会排队，给太多会拖垮下游模型服务 */
    private int corePoolSize = 4;

    /** 最大线程数（突发并发时用） */
    private int maxPoolSize = 8;

    /** 等待队列长度：队列满了就直接拒绝新任务，避免任务堆到超时还没开始跑 */
    private int queueCapacity = 100;

    /** 单个用户同时进行中的任务上限（防滥用：一人刷 100 个任务会把队列占满） */
    private int maxPerUser = 2;

    public long getTtlMinutes() {
      return ttlMinutes;
    }

    public void setTtlMinutes(long ttlMinutes) {
      this.ttlMinutes = ttlMinutes;
    }

    public int getCorePoolSize() {
      return corePoolSize;
    }

    public void setCorePoolSize(int corePoolSize) {
      this.corePoolSize = corePoolSize;
    }

    public int getMaxPoolSize() {
      return maxPoolSize;
    }

    public void setMaxPoolSize(int maxPoolSize) {
      this.maxPoolSize = maxPoolSize;
    }

    public int getQueueCapacity() {
      return queueCapacity;
    }

    public void setQueueCapacity(int queueCapacity) {
      this.queueCapacity = queueCapacity;
    }

    public int getMaxPerUser() {
      return maxPerUser;
    }

    public void setMaxPerUser(int maxPerUser) {
      this.maxPerUser = maxPerUser;
    }
  }
}
