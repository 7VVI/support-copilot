package com.hmoob.supportcopilot.web.config.chatmodel;

import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 装配 {@link FallbackChatModel} 为 {@code @Primary} ChatModel ——
 * 这是整个降级特性的入口。完整使用说明见 {@link FallbackChatModel} 类 Javadoc。
 *
 * <h2>装配条件(全部满足才生效)</h2>
 * <ul>
 *   <li>classpath 有 {@link ChatModel} + {@link DashScopeChatModel}(Spring AI Alibaba starter 引入了)</li>
 *   <li>{@code agent.chat-model.fallback.enabled=true}(默认 true,可关闭)</li>
 *   <li>容器中至少有一个 ChatModel bean(DashScope starter 自动装配的)</li>
 * </ul>
 *
 * <h2>关闭 / 临时禁用</h2>
 * <pre>
 * # application.yml
 * agent.chat-model.fallback.enabled: false
 * # 或环境变量
 * AGENT_CHAT_MODEL_FALLBACK_ENABLED=false
 * </pre>
 * 关闭后本类不装配,容器中只有 DashScope 一个 ChatModel,行为完全等同于未引入本特性。
 *
 * <h2>OpenAiChatModel 为什么不作为 @Bean 暴露</h2>
 * <p>OpenAI starter 的 auto-config 已在 application.yml 里 exclude 掉。
 * 这里在 {@link #fallbackChatModel} @Bean 方法内部按 api-key 缺失条件本地手工构造,
 * 不暴露到 Spring 容器 —— 避免与 DashScope 的 ChatModel bean 在
 * {@code ObjectProvider<ChatModel>} 注入时产生歧义。FallbackChatModel 自己标 {@code @Primary},
 * 装配后所有下游 {@code ObjectProvider<ChatModel>} 拿到的是它。</p>
 *
 * <h2>启动期校验</h2>
 * <ul>
 *   <li>{@code providers.openai-compat.api-key} 留空 → 该 provider 自动从所有 chain 末尾剔除,
 *       日志 INFO 一行 "chain degraded"。</li>
 *   <li>{@code primary-default-model} 对应的 chain 解析后为空 → 启动失败
 *       ({@link IllegalStateException}),主模型至少要有一个候选档。</li>
 * </ul>
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass({ChatModel.class, DashScopeChatModel.class})
@ConditionalOnProperty(prefix = "agent.chat-model.fallback", name = "enabled",
        havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(ChatModelFallbackProperties.class)
public class ChatModelFallbackAutoConfiguration {

    @Bean("fallbackChatModel")
    @Primary
    @ConditionalOnBean(ChatModel.class)
    public ChatModel fallbackChatModel(ChatModel primaryChatModel,
                                       ChatModelFallbackProperties props) {
        log.info("ChatModelFallbackAutoConfiguration - building FallbackChatModel, primaryDefault={}",
                props.getPrimaryDefaultModel());

        OpenAiChatModel openAiCompat = buildOpenAiCompatIfConfigured(props);
        Map<String, ChatModel> providerBeans = new HashMap<>();
        providerBeans.put("dashscope", primaryChatModel);
        if (openAiCompat != null) {
            providerBeans.put("openai-compat", openAiCompat);
        }

        Map<String, List<ChatModelCandidate>> chains = resolveChains(props, providerBeans);

        ChatModelRetryPolicy retryPolicy = new ChatModelRetryPolicy(
                props.getRetry().getRetryableExceptions());

        return new FallbackChatModel(
                chains,
                props.getRetry(),
                props.getPrimaryDefaultModel(),
                primaryChatModel,
                retryPolicy);
    }

    private OpenAiChatModel buildOpenAiCompatIfConfigured(ChatModelFallbackProperties props) {
        ChatModelFallbackProperties.ProviderConfig cfg =
                props.getProviders() == null ? null : props.getProviders().get("openai-compat");
        if (cfg == null || StrUtil.isBlank(cfg.getApiKey())) {
            log.info("ChatModelFallbackAutoConfiguration - openai-compat provider not configured (api-key blank), chain degraded");
            return null;
        }
        String baseUrl = StrUtil.isBlank(cfg.getBaseUrl()) ? "https://api.openai.com" : cfg.getBaseUrl();
        log.info("ChatModelFallbackAutoConfiguration - building OpenAiChatModel with baseUrl={}", baseUrl);

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(cfg.getApiKey())
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .build();
    }

    private Map<String, List<ChatModelCandidate>> resolveChains(
            ChatModelFallbackProperties props,
            Map<String, ChatModel> providerBeans) {

        Map<String, List<ChatModelCandidate>> result = new HashMap<>();
        if (props.getChains() == null || props.getChains().isEmpty()) {
            log.warn("ChatModelFallbackAutoConfiguration - no chains configured, FallbackChatModel will passthrough");
            return result;
        }

        for (Map.Entry<String, List<ChatModelFallbackProperties.CandidateConfig>> entry : props.getChains().entrySet()) {
            String modelKey = entry.getKey();
            List<ChatModelCandidate> candidates = new ArrayList<>();
            for (ChatModelFallbackProperties.CandidateConfig cc : entry.getValue()) {
                ChatModel delegate = providerBeans.get(cc.getProvider());
                if (delegate == null) {
                    log.warn("ChatModelFallbackAutoConfiguration - chain[{}] candidate provider={} not registered (likely missing api-key), skipped",
                            modelKey, cc.getProvider());
                    continue;
                }
                candidates.add(new ChatModelCandidate(
                        cc.getProvider(),
                        cc.getModel(),
                        delegate,
                        cc.getProvider() + "/" + cc.getModel()));
            }
            if (candidates.isEmpty()) {
                if (modelKey.equals(props.getPrimaryDefaultModel())) {
                    throw new IllegalStateException(
                            "Fallback chain for primaryDefaultModel=" + modelKey + " is empty after resolution");
                }
                log.warn("ChatModelFallbackAutoConfiguration - chain[{}] empty after resolution, fallback disabled for this model",
                        modelKey);
            }
            result.put(modelKey, candidates);
        }
        return result;
    }
}
