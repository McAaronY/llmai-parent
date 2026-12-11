package com.yangyun.app.module.chat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 异步长任务的状态存储（Redis）。
 *
 * <p>为什么用 Redis 而不是数据库：任务状态是「几分钟内就会被消费掉」的临时数据， 落库要建表、要清理、还要考虑多实例一致性；Redis 天然带 TTL，到期自动消失，
 * 且多实例共享同一份状态（前端轮询打到哪台机器都能查到）。
 *
 * <p>key 设计：{@code llmai:chat:task:<taskId>}，与登录会话的 {@code llmai:} 前缀同风格。
 *
 * <p>为什么存 JSON 字符串而不是用 RedisTemplate 的对象序列化：任务结果里嵌着 ConversationAnswer（含 Map、List、嵌套对象），各项目的
 * RedisSerializer 配置不同， 显式用 ObjectMapper 序列化成字符串最可控，也不受 RedisTemplate 泛型配置影响。
 */
@Component
public class ChatTaskStore {

  private static final Logger log = LoggerFactory.getLogger(ChatTaskStore.class);

  /** 任务 key 前缀 */
  private static final String TASK_KEY_PREFIX = "llmai:chat:task:";

  /** 用户进行中任务索引前缀（用于限制单人并发数） */
  private static final String USER_TASK_KEY_PREFIX = "llmai:chat:task:user:";

  private final RedisTemplate<String, Object> redisTemplate;
  private final ObjectMapper objectMapper;
  private final ChatTaskProperties properties;

  public ChatTaskStore(
      RedisTemplate<String, Object> redisTemplate,
      ObjectMapper objectMapper,
      ChatTaskProperties properties) {
    this.redisTemplate = redisTemplate;
    this.objectMapper = objectMapper;
    this.properties = properties;
  }

  /**
   * 保存任务状态。
   *
   * <p>Redis 不可用时只记警告不抛异常：任务状态丢了前端会一直轮询到超时， 但总比因为 Redis 故障导致「连任务都提交不了」要好。
   *
   * @param task 任务快照
   */
  public void save(ChatTask task) {
    if (task == null || task.taskId() == null) {
      return;
    }
    Duration ttl = Duration.ofMinutes(Math.max(1, properties.getAsyncTask().getTtlMinutes()));
    try {
      redisTemplate.opsForValue().set(taskKey(task.taskId()), writeJson(task), ttl);
    } catch (DataAccessException | JsonProcessingException e) {
      log.warn("异步任务状态写入 Redis 失败: taskId={}, err={}", task.taskId(), e.getMessage());
    }
  }

  /**
   * 读取任务状态。
   *
   * @param taskId 任务 ID
   * @return 任务快照；不存在或已过期返回 empty
   */
  public Optional<ChatTask> find(String taskId) {
    if (taskId == null || taskId.isBlank()) {
      return Optional.empty();
    }
    try {
      Object raw = redisTemplate.opsForValue().get(taskKey(taskId));
      if (raw == null) {
        return Optional.empty();
      }
      return Optional.of(readJson(raw));
    } catch (DataAccessException | JsonProcessingException e) {
      log.warn("异步任务状态读取失败: taskId={}, err={}", taskId, e.getMessage());
      return Optional.empty();
    }
  }

  /**
   * 统计某用户进行中的任务数（PENDING / RUNNING）。
   *
   * <p>用于限制单人并发：一人刷几十个长任务会把线程池和下游模型服务打满。
   *
   * @param userId 用户 ID，未登录为 null
   * @return 进行中任务数；查不到按 0 算
   */
  public int countRunning(Long userId) {
    if (userId == null) {
      return 0;
    }
    try {
      Object raw = redisTemplate.opsForValue().get(userKey(userId));
      if (!(raw instanceof Number number)) {
        return 0;
      }
      return number.intValue();
    } catch (DataAccessException e) {
      log.warn("异步任务并发数读取失败: userId={}, err={}", userId, e.getMessage());
      return 0;
    }
  }

  /**
   * 递增 / 递减用户进行中任务计数。
   *
   * @param userId 用户 ID，未登录跳过
   * @param delta 增量（+1 表示新提交，-1 表示已结束）
   */
  public void changeRunning(Long userId, int delta) {
    if (userId == null) {
      return;
    }
    Duration ttl = Duration.ofMinutes(Math.max(1, properties.getAsyncTask().getTtlMinutes()));
    try {
      String key = userKey(userId);
      Long current = redisTemplate.opsForValue().increment(key, delta);
      if (current != null && current <= 0) {
        redisTemplate.delete(key);
      } else {
        redisTemplate.expire(key, ttl);
      }
    } catch (DataAccessException e) {
      log.warn("异步任务并发计数更新失败: userId={}, err={}", userId, e.getMessage());
    }
  }

  /**
   * 删除任务（取消后清理）。
   *
   * @param taskId 任务 ID
   */
  public void delete(String taskId) {
    if (taskId == null || taskId.isBlank()) {
      return;
    }
    try {
      redisTemplate.delete(taskKey(taskId));
    } catch (DataAccessException e) {
      log.warn("异步任务状态删除失败: taskId={}, err={}", taskId, e.getMessage());
    }
  }

  private String taskKey(String taskId) {
    return TASK_KEY_PREFIX + taskId;
  }

  private String userKey(Long userId) {
    return USER_TASK_KEY_PREFIX + userId;
  }

  private String writeJson(ChatTask task) throws JsonProcessingException {
    return objectMapper.writeValueAsString(task);
  }

  /** Redis 里可能是 String（本类写入）也可能是反序列化后的对象，两种都兼容 */
  private ChatTask readJson(Object raw) throws JsonProcessingException {
    if (raw instanceof String text) {
      return objectMapper.readValue(text, ChatTask.class);
    }
    return objectMapper.convertValue(raw, ChatTask.class);
  }
}
