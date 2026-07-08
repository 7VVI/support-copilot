package com.hmoob.supportcopilot.web.config.chatmodel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 多层降级配置。绑定 {@code agent.chat-model.fallback.*}。
 *
 * <p>典型 yml 形态:</p>
 * <pre>
 * agent:
 *   chat-model:
 *     fallback:
 *       enabled: true
 *       primary-default-model: qwen-max
 *       retry:
 *         max-attempts: 2
 *         initial-backoff-ms: 500
 *         multiplier: 2.0
 *         jitter-ms: 200
 *         retryable-exceptions:
 *           - java.net.SocketTimeoutException
 *       chains:
 *         qwen-max:
 *           - provider: dashscope
 *             model: qwen-max
 *           - provider: dashscope
 *             model: qwen-plus
 *           - provider: openai-compat
 *             model: deepseek-chat
 *       providers:
 *         openai-compat:
 *           base-url: https://api.deepseek.com
 *           api-key: ${FALLBACK_OPENAI_API_KEY:}
 * </pre>
 */
@Data
@Validated
@ConfigurationProperties(prefix = "agent.chat-model.fallback")
public class ChatModelFallbackProperties {

    private boolean enabled = true;

    @NotBlank
    private String primaryDefaultModel = "qwen-max";

    @Valid
    @NotNull
    private Retry retry = new Retry();

    @Valid
    private Map<String, List<CandidateConfig>> chains = new HashMap<>();

    @Valid
    private Map<String, ProviderConfig> providers = new HashMap<>();

    @Data
    public static class Retry {
        @Min(0) @Max(5)
        private int maxAttempts = 2;

        @Min(0)
        private long initialBackoffMs = 500;

        @Min(1)
        private double multiplier = 2.0;

        @Min(0)
        private long jitterMs = 200;

        @NotEmpty
        private List<String> retryableExceptions = new ArrayList<>(List.of(
                "java.net.SocketTimeoutException",
                "org.springframework.web.client.HttpServerErrorException",
                "org.springframework.web.client.ResourceAccessException"
        ));
    }

    @Data
    public static class CandidateConfig {
        @NotBlank
        private String provider;

        @NotBlank
        private String model;
    }

    @Data
    public static class ProviderConfig {
        private String baseUrl;
        private String apiKey;
    }
}
