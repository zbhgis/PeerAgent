package com.peeragent.agent.service.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.MessageRole;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis 短期记忆服务。
 *
 * <p>每个会话只保留最近 N 轮上下文，完整对话仍然写入 MySQL 作为长期记忆。</p>
 *
 * <p>【Redis 短期记忆实现】
 * 功能定位：按会话把最近 N 轮对话消息缓存在 Redis List 中，供 MemoryAgent 快速组装上下文，避免每轮都回查 MySQL。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：通过 StringRedisTemplate 操作 Redis List，key 为 peeragent:chat:short-memory:{sessionId}，
 *    元素是 MemoryMessage(role, content) 记录类的 JSON 序列化字符串。
 * 2. 核心读写流程：append() 右推新消息后 trim 到最近 messageLimit() 条并刷新 TTL；recent() 按插入顺序读出
 *    全部缓存消息；refresh() 先删除原 key 再整批重建，供 Redis 为空时从 MySQL 长期聊天记录回填。
 * 3. 与上下层模块的衔接：MemoryAgent 每轮调用 recent() 读取缓存，并在 Redis 为空时从 ChatMessageRepository
 *    读取 MySQL 长期记录后调用 refresh() 回填；聊天主流程在消息落库后调用 append() 增量写入。
 * 4. 配置项：chat.short-memory-ttl-hours 控制 TTL（小时数，默认 24，下限 1）；chat.history-limit 换算消息
 *    条数上限（historyLimit * 2，下限 2）。
 * 5. 边界与错误处理：Redis 不可用或消息序列化/反序列化失败时，append/recent/refresh 均捕获异常并以 debug
 *    日志跳过，保证聊天主流程不因短期记忆故障而中断。
 */
@Service
public class ShortTermMemoryService {

    private static final Logger log = LoggerFactory.getLogger(ShortTermMemoryService.class);
    private static final String KEY_PREFIX = "peeragent:chat:short-memory:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final PeerAgentProperties properties;

    public ShortTermMemoryService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            PeerAgentProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 增量追加一条会话消息：右推入 List 并裁剪到条数上限，同时刷新 TTL。
     * Redis 异常时仅打 debug 日志，不阻断聊天主流程。
     */
    public void append(String sessionId, MessageRole role, String content) {
        try {
            String key = key(sessionId);
            String value = objectMapper.writeValueAsString(new MemoryMessage(role, content));
            redisTemplate.opsForList().rightPush(key, value);
            redisTemplate.opsForList().trim(key, -messageLimit(), -1);
            redisTemplate.expire(key, ttl());
        } catch (Exception exception) {
            log.debug("Redis short-term memory append skipped: {}", exception.getMessage());
        }
    }

    /**
     * 读取会话的最近缓存消息：逐条反序列化，坏数据返回 null 被过滤；
     * Redis 为空或异常时返回空列表，由调用方决定回退 MySQL。
     */
    public List<MemoryMessage> recent(String sessionId) {
        try {
            List<String> values = redisTemplate.opsForList().range(key(sessionId), 0, -1);
            if (values == null || values.isEmpty()) {
                return List.of();
            }
            return values.stream()
                    .map(this::readMessage)
                    .filter(message -> message != null)
                    .toList();
        } catch (Exception exception) {
            log.debug("Redis short-term memory read skipped: {}", exception.getMessage());
            return List.of();
        }
    }

    /**
     * 整批重建会话缓存：删除旧 key 后重写最近 messageLimit() 条并刷新 TTL。
     * 用于 Redis 为空时由 MemoryAgent 用 MySQL 长期聊天记录回填。
     */
    public void refresh(String sessionId, List<MemoryMessage> messages) {
        if (messages.isEmpty()) {
            return;
        }
        try {
            String key = key(sessionId);
            redisTemplate.delete(key);
            List<String> values = messages.stream()
                    .skip(Math.max(0, messages.size() - messageLimit()))
                    .map(this::writeMessage)
                    .toList();
            redisTemplate.opsForList().rightPushAll(key, values);
            redisTemplate.expire(key, ttl());
        } catch (Exception exception) {
            log.debug("Redis short-term memory refresh skipped: {}", exception.getMessage());
        }
    }

    private MemoryMessage readMessage(String value) {
        try {
            return objectMapper.readValue(value, MemoryMessage.class);
        } catch (Exception exception) {
            return null;
        }
    }

    private String writeMessage(MemoryMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serialize memory message", exception);
        }
    }

    private int messageLimit() {
        return Math.max(2, properties.getChat().getHistoryLimit() * 2);
    }

    private Duration ttl() {
        return Duration.ofHours(Math.max(1, properties.getChat().getShortMemoryTtlHours()));
    }

    private String key(String sessionId) {
        return KEY_PREFIX + sessionId;
    }

    public record MemoryMessage(MessageRole role, String content) {
    }
}
