package com.hmoob.supportcopilot.intent.l4;

import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agent.dialog", name = "store", havingValue = "redis")
public class RedisDialogStateStore implements DialogStateStore {

    private static final String KEY_PREFIX = "supportcopilot:state:";
    private static final Duration TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Override
    public DialogState getOrCreate(String sessionId) {
        String key = KEY_PREFIX + sessionId;
        String json = redisTemplate.opsForValue().get(key);
        if (StrUtil.isBlank(json)) {
            DialogState state = new DialogState();
            state.setSessionId(sessionId);
            save(state);
            return state;
        }
        try {
            return objectMapper.readValue(json, DialogState.class);
        } catch (Exception e) {
            log.error("Failed to deserialize DialogState for sessionId={}, creating fresh", sessionId, e);
            DialogState state = new DialogState();
            state.setSessionId(sessionId);
            save(state);
            return state;
        }
    }

    @Override
    public Optional<DialogState> get(String sessionId) {
        String json = redisTemplate.opsForValue().get(KEY_PREFIX + sessionId);
        if (StrUtil.isBlank(json)) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, DialogState.class));
        } catch (Exception e) {
            log.error("Failed to deserialize DialogState", e);
            return Optional.empty();
        }
    }

    @Override
    public void save(DialogState state) {
        try {
            String json = objectMapper.writeValueAsString(state);
            redisTemplate.opsForValue().set(KEY_PREFIX + state.getSessionId(), json, TTL);
        } catch (Exception e) {
            log.error("Failed to serialize DialogState", e);
        }
    }

    @Override
    public void clear(String sessionId) {
        redisTemplate.delete(KEY_PREFIX + sessionId);
    }
}
