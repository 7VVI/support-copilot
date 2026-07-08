package com.hmoob.supportcopilot.graph.streaming;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * ThreadLocal 持有 SseEmitter,让 graph 节点能推送事件而不需要修改节点签名。
 */
@Slf4j
public final class ChatEventBridge {

    private static final ThreadLocal<SseEmitter> HOLDER = new ThreadLocal<>();
    /** 标记当前线程是否已通过 emit 发出过 "final" 事件 —— 用于 controller 兜底补发。 */
    private static final ThreadLocal<Boolean> FINAL_EMITTED = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ChatEventBridge() {}

    public static void bind(SseEmitter emitter) {
        HOLDER.set(emitter);
        FINAL_EMITTED.set(Boolean.FALSE);
    }

    public static SseEmitter current() {
        return HOLDER.get();
    }

    public static void unbind() {
        HOLDER.remove();
        FINAL_EMITTED.remove();
    }

    public static boolean isActive() {
        return HOLDER.get() != null;
    }

    /** 当前线程是否已发出过 "final" 事件。 */
    public static boolean hasEmittedFinal() {
        return Boolean.TRUE.equals(FINAL_EMITTED.get());
    }

    public static void emit(String event, Object data) {
        SseEmitter emitter = HOLDER.get();
        if (emitter == null) {
            return;  // 同步路径(无 SSE)静默跳过
        }
        try {
            String json = data instanceof String s ? s : OBJECT_MAPPER.writeValueAsString(data);
            emitter.send(SseEmitter.event()
                    .name(event)
                    .data(json, MediaType.APPLICATION_JSON));
            if ("final".equals(event)) {
                FINAL_EMITTED.set(Boolean.TRUE);
            }
        } catch (Exception e) {
            log.warn("Failed to emit SSE event {}: {}", event, e.getMessage());
        }
    }

    public static void emitError(int code, String msg) {
        emit("error", java.util.Map.of("code", code, "msg", msg));
    }
}
