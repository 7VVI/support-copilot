package com.hmoob.supportcopilot.web.controller;

import com.hmoob.supportcopilot.common.api.Result;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.graph.config.ChatRunner;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Chat 控制器:同步 / SSE 两条入口。
 *
 * <p><b>Session 级串行化:</b>同一 sessionId 的多次请求用 {@link ReentrantLock} 串行化,
 * 避免用户快速连发时多个 graph 线程并行读写 {@code ChatMemory} 导致回复错位
 * (典型症状:第 N+1 轮看到第 N 轮的回复、memory 中 user/assistant 消息交错配对)。</p>
 *
 * <p>锁粒度为 sessionId,不同会话互不影响。超时(默认 60s)内未获取锁则直接返回错误,
 * 防止异常请求堆积。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatRunner chatRunner;

    /** 每 session 一把锁,串行化该会话的所有 graph 执行。 */
    private final ConcurrentHashMap<String, ReentrantLock> sessionLocks = new ConcurrentHashMap<>();

    /** 单次请求最长等待锁的时间(毫秒)。超时则放弃,返回错误。 */
    private static final long LOCK_TIMEOUT_MS = 60_000L;

    @PostMapping("/sync")
    public Result<IntentMatchVO> chatSync(@RequestBody IntentRecognizeBO bo) {
        return Result.success(executeWithSessionLock(bo));
    }

    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody IntentRecognizeBO bo) {
        SseEmitter emitter = new SseEmitter(60_000L);

        new Thread(() -> {
            try {
                ChatEventBridge.bind(emitter);
                IntentMatchVO vo = executeWithSessionLock(bo);
                // graph 正常跑完时 FinalizeNode 已 emit "final";
                // 仅当锁超时/中断导致 graph 未执行时,此处兜底 emit "final",
                // 避免前端卡在 loading。
                if (!ChatEventBridge.hasEmittedFinal()) {
                    ChatEventBridge.emit("final", java.util.Map.of(
                            "finalAnswer", vo.getReply() != null ? vo.getReply() : "",
                            "finalLayer", vo.getFinalLayer() != null ? vo.getFinalLayer().name() : "",
                            "needUserResponse", Boolean.TRUE.equals(vo.getNeedUserResponse())
                    ));
                }
                emitter.complete();
            } catch (Exception e) {
                ChatEventBridge.emitError(5000, e.getMessage());
                emitter.completeWithError(e);
            } finally {
                ChatEventBridge.unbind();
            }
        }, "sse-chat-" + bo.getSessionId()).start();

        return emitter;
    }

    /**
     * 获取 sessionId 对应的锁,执行 graph,完成后释放。
     *
     * <p>锁是 lazy 创建的 —— 第一次见到某 sessionId 时 putIfAbsent,后续复用。
     * 旧 session 的锁会留在 map 里(弱一致性),TTL 由 RedisChatMemoryRepository 兜底清理。</p>
     *
     * <p>异常兜底:graph 抛错时返回 OOD VO,保证调用方拿到的始终是非空结果。
     * 这个兜底逻辑在 ChatRunner 内部已实现,此处不再重复。</p>
     */
    private IntentMatchVO executeWithSessionLock(IntentRecognizeBO bo) {
        String sessionId = bo.getSessionId();
        ReentrantLock lock = sessionLocks.computeIfAbsent(sessionId, k -> new ReentrantLock());
        boolean acquired = false;
        long startTime = System.currentTimeMillis();
        try {
            log.info("ChatController - attempting to acquire lock, sessionId={}", sessionId);
            acquired = lock.tryLock(LOCK_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (!acquired) {
                log.warn("Session lock timeout, sessionId={}, waitMs={}", sessionId, LOCK_TIMEOUT_MS);
                IntentMatchVO vo = new IntentMatchVO();
                vo.setReply("当前会话繁忙,请稍后再试。");
                vo.setNeedUserResponse(false);
                return vo;
            }
            log.info("ChatController - lock acquired, sessionId={}, waitMs={}", sessionId, System.currentTimeMillis() - startTime);
            IntentMatchVO result = chatRunner.run(bo);
            log.info("ChatController - graph completed, sessionId={}, totalMs={}", sessionId, System.currentTimeMillis() - startTime);
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Session lock interrupted, sessionId={}", sessionId);
            IntentMatchVO vo = new IntentMatchVO();
            vo.setReply("请求被中断,请重试。");
            vo.setNeedUserResponse(false);
            return vo;
        } finally {
            if (acquired) {
                lock.unlock();
                log.info("ChatController - lock released, sessionId={}", sessionId);
            }
        }
    }
}
