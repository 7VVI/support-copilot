package com.hmoob.supportcopilot.graph.memory;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 基于 Redis 的 ChatMemoryRepository —— 每个会话一个 List,存储最近 N 条 message。
 *
 * <p>激活方式:{@code agent.dialog.memory.store=redis}(默认装配)。
 * 未配 Redis(测试环境)时此 Bean 不装配,降级到 {@link InMemoryChatMemoryRepository}
 * 由 Spring AI 默认提供。</p>
 *
 * <p>存储格式:List 元素为 JSON {@code {"type":"USER|ASSISTANT|SYSTEM","content":"..."}}。
 * TTL 30 分钟,长期空闲会话自动清理。</p>
 *
 * <p>{@code saveAll} 语义为"全量覆盖":先 DEL 再 RPUSH,跟 MessageWindowChatMemory
 * 的内存 trim 后整批回写行为对齐。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agent.dialog.memory", name = "store",
        havingValue = "redis", matchIfMissing = true)
public class RedisChatMemoryRepository implements ChatMemoryRepository {

    private static final String KEY_PREFIX = "supportcopilot:memory:";
    private static final Duration TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public List<String> findConversationIds() {
        // SCAN keys —— 用于管理面板/调试。生产环境慎用(KEYS 会阻塞),但低 QPS 场景可接受。
        java.util.Set<String> keys = redisTemplate.keys(KEY_PREFIX + "*");
        if (CollUtil.isEmpty(keys)) {
            return Collections.emptyList();
        }
        List<String> ids = new ArrayList<>(keys.size());
        for (String key : keys) {
            ids.add(key.substring(KEY_PREFIX.length()));
        }
        return ids;
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        String key = KEY_PREFIX + conversationId;
        List<String> jsonList = redisTemplate.opsForList().range(key, 0, -1);
        if (CollUtil.isEmpty(jsonList)) {
            return Collections.emptyList();
        }
        List<Message> messages = new ArrayList<>(jsonList.size());
        for (String json : jsonList) {
            Message m = deserialize(json);
            if (ObjectUtil.isNotNull(m)) {
                messages.add(m);
            }
        }
        return messages;
    }

    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        String key = KEY_PREFIX + conversationId;
        if (CollUtil.isEmpty(messages)) {
            redisTemplate.delete(key);
            return;
        }
        List<String> jsonList = new ArrayList<>(messages.size());
        for (Message m : messages) {
            String json = serialize(m);
            if (ObjectUtil.isNotNull(json)) {
                jsonList.add(json);
            }
        }
        // 全量覆盖:DEL + RPUSH 一气呵成,避免脏数据
        redisTemplate.delete(key);
        if (!jsonList.isEmpty()) {
            redisTemplate.opsForList().rightPushAll(key, jsonList);
            redisTemplate.expire(key, TTL);
        }
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        redisTemplate.delete(KEY_PREFIX + conversationId);
    }

    private String serialize(Message message) {
        try {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("type", message.getMessageType().name());
            node.put("content", message.getText() == null ? "" : message.getText());
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize message, type={}", message.getMessageType(), e);
            return null;
        }
    }

    private Message deserialize(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            String type = node.path("type").asText(MessageType.USER.name());
            String content = node.path("content").asText("");
            MessageType mt = MessageType.valueOf(type);
            return switch (mt) {
                case USER -> new UserMessage(content);
                case ASSISTANT -> new AssistantMessage(content);
                case SYSTEM -> new SystemMessage(content);
                case TOOL -> new UserMessage(content); // tool message 不常出现在 history,降级为 user
            };
        } catch (Exception e) {
            log.warn("Failed to deserialize message json={}", json, e);
            return null;
        }
    }
}
