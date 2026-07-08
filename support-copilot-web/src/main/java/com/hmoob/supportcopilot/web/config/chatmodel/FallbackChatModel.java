package com.hmoob.supportcopilot.web.config.chatmodel;

import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * ChatModel 装饰器 —— 标 {@code @Primary} 后,所有 {@code ObjectProvider<ChatModel>}
 * 自动拿到它,7 个 ChatClient 零改动获得三层降级能力。
 *
 * <h2>三层降级顺序</h2>
 * <ol>
 *   <li><b>Layer 1 原地重试</b>:同一候选 retry {@code maxAttempts} 次,指数退避 + 抖动。
 *       只对 {@link ChatModelRetryPolicy#isRetryable(Throwable)} 返回 true 的异常重试
 *       (timeout / 5xx / ResourceAccessException);4xx / 内容过滤 / NPE 等不重试。</li>
 *   <li><b>Layer 2 同家换模型</b>:跳到 chain 中下一个 {@link ChatModelCandidate}。
 *       例如 DashScope qwen-max 失败 → 切 qwen-plus(共用同一 ChatModel bean,只覆写 model 名)。</li>
 *   <li><b>Layer 3 换厂家</b>:切到 OpenAI 兼容协议的 ChatModel(DeepSeek / Moonshot / 自建 vLLM 等)。</li>
 * </ol>
 * 三层全部失败 → 抛 {@link FallbackException} → 触发调用方现有的 stub fallback
 * (LlmDraftStrategy→StubDraftStrategy、OodHandler→模板、L3LlmClassifier→低置信度、
 * Reflection→passthrough 8.0、QueryRewriteNode→原 query),用户看到的是 stub 回复而非 500。
 *
 * <h2>如何启用 / 禁用</h2>
 * <pre>
 * # application.yml
 * agent:
 *   chat-model:
 *     fallback:
 *       enabled: true               # 默认 true;false 时本装饰器不装配,行为同未引入本特性
 *       primary-default-model: qwen-max
 *       chains:
 *         qwen-max:
 *           - { provider: dashscope,    model: qwen-max }     # Layer 1 主
 *           - { provider: dashscope,    model: qwen-plus }    # Layer 2 同家换模型
 *           - { provider: openai-compat, model: deepseek-chat } # Layer 3 换厂家
 * </pre>
 * 关键环境变量:
 * <ul>
 *   <li>{@code FALLBACK_OPENAI_API_KEY}   备用 provider 的 key(空 → Layer 3 自动剔除)</li>
 *   <li>{@code FALLBACK_OPENAI_BASE_URL}  OpenAI 兼容协议 baseUrl(默认 https://api.deepseek.com)</li>
 *   <li>{@code FALLBACK_OPENAI_MODEL}     备用 model 名(默认 deepseek-chat)</li>
 * </ul>
 *
 * <h2>调用方不需要做什么</h2>
 * <p>现有的 5 个调用方(LlmDraftStrategy / OodHandler / L3LlmClassifier /
 * LlmReflectionStrategy / QueryRewriteNode)已经是 {@code catch (Exception e) → 各自 stub}。
 * {@link FallbackException} 继承 {@link RuntimeException},自动被捕获,无需改一行代码。</p>
 *
 * <h2>新加 ChatClient 时</h2>
 * <p>如果新 ChatClient 用 ChatOptions 指定了一个 chain 里不存在的 model(如 {@code qwen-long}),
 * 本装饰器会 WARN 一行,passthrough 到 DashScope ChatModel 直接调用一次 —— 不会触发降级,
 * 也不会报错。要给它配降级链,在 yml 的 {@code chains:} 下加一条 key 同名的 chain 即可。</p>
 *
 * <h2>实现限制</h2>
 * <ul>
 *   <li>只实现同步 {@code call(Prompt)},流式方法走 ChatModel 接口默认实现(抛
 *       UnsupportedOperationException)。当前 7 个 ChatClient 全用 {@code .call()},无影响。</li>
 *   <li>{@code withModel} 只透传 temperature,其它 ChatOptions 字段(maxTokens/topP 等)在
 *       候选切换时不复制。现有 ChatClient 只设 temperature,无影响。</li>
 * </ul>
 *
 * @see ChatModelFallbackAutoConfiguration 装配逻辑
 * @see ChatModelFallbackProperties 配置 schema
 * @see FallbackException 全候选耗尽时抛出
 */
@Slf4j
public class FallbackChatModel implements ChatModel {

    private final Map<String, List<ChatModelCandidate>> chains;
    private final ChatModelFallbackProperties.Retry retryConfig;
    private final String primaryDefaultModel;
    /** 未知 model key 时直接 passthrough 的兜底 ChatModel(DashScope bean)。 */
    private final ChatModel passthroughModel;
    private final ChatModelRetryPolicy retryPolicy;

    public FallbackChatModel(Map<String, List<ChatModelCandidate>> chains,
                             ChatModelFallbackProperties.Retry retryConfig,
                             String primaryDefaultModel,
                             ChatModel passthroughModel,
                             ChatModelRetryPolicy retryPolicy) {
        this.chains = chains;
        this.retryConfig = retryConfig;
        this.primaryDefaultModel = primaryDefaultModel;
        this.passthroughModel = passthroughModel;
        this.retryPolicy = retryPolicy;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        String modelKey = resolveModelKey(prompt);
        List<ChatModelCandidate> chain = chains.get(modelKey);
        if (chain == null || chain.isEmpty()) {
            log.warn("FallbackChatModel - no chain for model {}, passthrough", modelKey);
            return passthroughModel.call(prompt);
        }

        List<Throwable> causes = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            ChatModelCandidate c = chain.get(i);
            Prompt overridden = withModel(prompt, c.model());
            for (int attempt = 0; attempt <= retryConfig.getMaxAttempts(); attempt++) {
                long t0 = System.nanoTime();
                try {
                    ChatResponse resp = c.chatModel().call(overridden);
                    long latencyMs = (System.nanoTime() - t0) / 1_000_000;
                    if (i > 0 || attempt > 0) {
                        log.warn("FallbackChatModel recovered at candidate={} attempt={} latencyMs={}",
                                c.label(), attempt, latencyMs);
                    }
                    if (isEmptyContent(resp)) {
                        log.warn("FallbackChatModel candidate={} returned empty content, switching", c.label());
                        break;  // 切下一档,不入 causes
                    }
                    return resp;
                } catch (Throwable e) {
                    long latencyMs = (System.nanoTime() - t0) / 1_000_000;
                    causes.add(e);
                    log.warn("FallbackChatModel candidate={} attempt={} failed latencyMs={} err={}",
                            c.label(), attempt, latencyMs, e.toString());
                    if (!retryPolicy.isRetryable(e) || attempt == retryConfig.getMaxAttempts()) {
                        break;  // 跳下一档
                    }
                    sleepQuietly(backoff(retryConfig, attempt));
                }
            }
        }
        throw new FallbackException("All candidates exhausted for model=" + modelKey, causes);
    }

    private String resolveModelKey(Prompt prompt) {
        if (prompt == null || prompt.getOptions() == null) {
            return primaryDefaultModel;
        }
        String m = prompt.getOptions().getModel();
        return StrUtil.isNotBlank(m) ? m : primaryDefaultModel;
    }

    private Prompt withModel(Prompt p, String model) {
        ChatOptions original = p == null ? null : p.getOptions();
        Double temperature = original != null && original.getTemperature() != null
                ? original.getTemperature() : null;
        ChatOptions newOptions = ChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .build();
        return new Prompt(p.getInstructions(), newOptions);
    }

    private boolean isEmptyContent(ChatResponse resp) {
        if (resp == null || resp.getResult() == null || resp.getResult().getOutput() == null) {
            return true;
        }
        String text = resp.getResult().getOutput().getText();
        return StrUtil.isBlank(text);
    }

    /** 计算 attempt N 的退避时长(毫秒)。包可见,便于单测。 */
    long backoff(ChatModelFallbackProperties.Retry cfg, int attempt) {
        double base = cfg.getInitialBackoffMs() * Math.pow(cfg.getMultiplier(), attempt);
        long jitter = cfg.getJitterMs() > 0
                ? ThreadLocalRandom.current().nextLong(0, cfg.getJitterMs())
                : 0;
        return (long) base + jitter;
    }

    private void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
