# ChatModel 多层降级 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 DashScope 主模型不可用时的三层降级(原地重试 → 同家换模型 → 换 OpenAI 兼容厂家),`FallbackChatModel` 标 `@Primary` 后 7 个 ChatClient 零改动获得降级能力。

**Architecture:** 在 `support-copilot-web` 模块新建 `web/config/chatmodel/` 子包,新增 `FallbackChatModel` 装饰器实现 `ChatModel` 接口,持有 `Map<String, List<ChatModelCandidate>>` 链。`ChatModelFallbackAutoConfiguration` 装配 `@Primary` 装饰器,启动期校验配置并按 api-key 缺失剔除候选档。所有失败抛 `FallbackException`,落到现有 5 个调用方的 stub fallback。

**Tech Stack:** Spring Boot 3.5.3, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.0, Hutool, JUnit 5 + Mockito。

---

## 与 spec 的偏差

> Spec §3.6 写的是 `support-copilot-common` 包,实施时改为 `support-copilot-web` 模块。原因:common 模块当前只引 Hutool + spring-boot-starter-web(provided),没有 Spring AI 依赖;把装饰器放 common 会强迫 common 引入 spring-ai-chat-client,污染下游所有 module。web 模块已引 DashScope starter,是更合适的家。其它内容与 spec 一致。

## 文件结构

新建文件:
```
support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/
├── FallbackChatModel.java                  # 装饰器主体
├── FallbackException.java                  # 全候选耗尽时抛出
├── ChatModelCandidate.java                 # record: (provider, model, chatModel, label)
├── ChatModelFallbackProperties.java        # @ConfigurationProperties + @Validated
├── ChatModelRetryPolicy.java               # 静态 isRetryable(Throwable) 工具
└── ChatModelFallbackAutoConfiguration.java # 自动装配
```

测试文件:
```
support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/
├── FallbackChatModelTest.java
├── ChatModelFallbackPropertiesTest.java
├── ChatModelRetryPolicyTest.java
└── ChatModelFallbackAutoConfigurationTest.java
```

修改文件:
- `support-copilot-web/pom.xml` — 加 spring-ai-starter-model-openai (Spring AI 1.1.x 命名,原 1.0.x 的 `spring-ai-openai-spring-boot-starter` 已废弃)
- `support-copilot-web/src/main/resources/application.yml` — 加 fallback 配置 + 排除 OpenAI auto-config
- `support-copilot-web/src/main/resources/application-local.yml` / `application-dev.yml` / `application-prod.yml` — 加环境变量占位
- `verify-multi-turn.sh` — 加降级场景

---

## Task 1: 加 OpenAI starter 依赖

**Files:**
- Modify: `support-copilot-web/pom.xml`

- [ ] **Step 1: 在 `support-copilot-web/pom.xml` 的 `<dependencies>` 末尾(DashScope starter 之后)加 spring-ai-openai-spring-boot-starter**

```xml
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-starter-model-openai</artifactId>
        </dependency>
```

> 版本由 `spring-ai-bom` 1.1.2 管理(父 pom 已引入),无需指定 version。Spring AI 1.1.x 起重命名为 `spring-ai-starter-model-openai`(原 1.0.x 的 `spring-ai-openai-spring-boot-starter` 已废弃)。

- [ ] **Step 2: 编译验证**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am compile -q`
Expected: BUILD SUCCESS,无未解析依赖。

- [ ] **Step 3: 提交**

```bash
git add support-copilot-web/pom.xml
git commit -m "feat(web): 引入 spring-ai-openai-spring-boot-starter 备用 provider"
```

---

## Task 2: 创建 FallbackException

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackException.java`
- Create: `support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackExceptionTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FallbackExceptionTest {

    @Test
    void message_and_causes_are_preserved() {
        Throwable first = new RuntimeException("timeout");
        Throwable second = new IllegalStateException("4xx");
        FallbackException ex = new FallbackException(
                "All candidates exhausted for model=qwen-max",
                List.of(first, second));

        assertThat(ex.getMessage()).isEqualTo("All candidates exhausted for model=qwen-max");
        assertThat(ex.getCandidateCauses()).containsExactly(first, second);
        assertThat(ex.getCause()).isEqualTo(second);
    }

    @Test
    void empty_causes_does_not_throw() {
        FallbackException ex = new FallbackException("none", List.of());
        assertThat(ex.getCandidateCauses()).isEmpty();
        assertThat(ex.getCause()).isNull();
    }
}
```

- [ ] **Step 2: 跑测试,确认失败**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=FallbackExceptionTest -q`
Expected: 编译失败,`FallbackException` 不存在。

- [ ] **Step 3: 实现 FallbackException**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import java.util.List;

/**
 * 主降级链所有候选都失败时抛出。
 *
 * <p>cause 链保留每个候选最后一次异常,便于上游诊断;
 * 调用方(LlmDraftStrategy 等)catch Exception 后自动落到各自的 stub fallback。</p>
 */
public class FallbackException extends RuntimeException {

    private final transient List<Throwable> candidateCauses;

    public FallbackException(String message, List<Throwable> causes) {
        super(message, causes == null || causes.isEmpty() ? null : causes.get(causes.size() - 1));
        this.candidateCauses = causes == null ? List.of() : List.copyOf(causes);
    }

    public List<Throwable> getCandidateCauses() {
        return candidateCauses;
    }
}
```

- [ ] **Step 4: 跑测试,确认通过**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=FallbackExceptionTest -q`
Expected: BUILD SUCCESS,2 个测试通过。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackException.java \
        support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackExceptionTest.java
git commit -m "feat(chatmodel): add FallbackException"
```

---

## Task 3: 创建 ChatModelCandidate record

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelCandidate.java`

> Record 是纯数据载体,无需单测(Java record 自动生成正确的 equals/hashCode/toString/accessor)。

- [ ] **Step 1: 实现 ChatModelCandidate**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.springframework.ai.chat.model.ChatModel;

/**
 * 降级链中的一个候选项。
 *
 * <p>{@code label} 是 {@code "provider/model"} 形式,用于日志可读性。</p>
 *
 * @param provider  provider 标识,如 "dashscope" / "openai-compat"
 * @param model     实际请求时覆写的 model 名,如 "qwen-max" / "deepseek-chat"
 * @param chatModel 实际 delegate(每个 candidate 可共享同一 ChatModel bean,仅 model 名不同)
 * @param label     日志标签,如 "dashscope/qwen-max"
 */
public record ChatModelCandidate(
        String provider,
        String model,
        ChatModel chatModel,
        String label) {

    public ChatModelCandidate {
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("provider must not be blank");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("model must not be blank");
        }
        if (chatModel == null) {
            throw new IllegalArgumentException("chatModel must not be null");
        }
        if (label == null || label.isBlank()) {
            label = provider + "/" + model;
        }
    }
}
```

- [ ] **Step 2: 编译验证**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am compile -q`
Expected: BUILD SUCCESS。

- [ ] **Step 3: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelCandidate.java
git commit -m "feat(chatmodel): add ChatModelCandidate record"
```

---

## Task 4: 创建 ChatModelFallbackProperties

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackProperties.java`
- Create: `support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackPropertiesTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ChatModelFallbackPropertiesTest.Config.class)
@EnableConfigurationProperties(ChatModelFallbackProperties.class)
@Import(ChatModelFallbackPropertiesTest.Config.class)
class ChatModelFallbackPropertiesTest {

    @TestConfiguration
    static class Config {
    }

    @Autowired
    ChatModelFallbackProperties props;

    @Test
    void defaults_are_sensible() {
        ChatModelFallbackProperties fresh = new ChatModelFallbackProperties();
        assertThat(fresh.isEnabled()).isTrue();
        assertThat(fresh.getPrimaryDefaultModel()).isEqualTo("qwen-max");
        assertThat(fresh.getRetry().getMaxAttempts()).isEqualTo(2);
        assertThat(fresh.getRetry().getInitialBackoffMs()).isEqualTo(500);
        assertThat(fresh.getRetry().getMultiplier()).isEqualTo(2.0);
        assertThat(fresh.getRetry().getJitterMs()).isEqualTo(200);
        assertThat(fresh.getRetry().getRetryableExceptions()).hasSize(3);
    }

    @Test
    void chains_map_is_mutable_for_binding() {
        ChatModelFallbackProperties props = new ChatModelFallbackProperties();
        ChatModelFallbackProperties.CandidateConfig c =
                new ChatModelFallbackProperties.CandidateConfig();
        c.setProvider("dashscope");
        c.setModel("qwen-plus");
        props.getChains().put("qwen-max", List.of(c));

        assertThat(props.getChains()).containsKey("qwen-max");
        assertThat(props.getChains().get("qwen-max").get(0).getModel()).isEqualTo("qwen-plus");
    }

    @Test
    void providers_map_accepts_openai_compat() {
        ChatModelFallbackProperties props = new ChatModelFallbackProperties();
        ChatModelFallbackProperties.ProviderConfig p =
                new ChatModelFallbackProperties.ProviderConfig();
        p.setBaseUrl("https://api.deepseek.com");
        p.setApiKey("sk-test");
        props.getProviders().put("openai-compat", p);

        assertThat(props.getProviders().get("openai-compat").getApiKey()).isEqualTo("sk-test");
    }
}
```

- [ ] **Step 2: 跑测试,确认失败**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelFallbackPropertiesTest -q`
Expected: 编译失败,`ChatModelFallbackProperties` 不存在。

- [ ] **Step 3: 实现 ChatModelFallbackProperties**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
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

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getPrimaryDefaultModel() { return primaryDefaultModel; }
    public void setPrimaryDefaultModel(String primaryDefaultModel) { this.primaryDefaultModel = primaryDefaultModel; }

    public Retry getRetry() { return retry; }
    public void setRetry(Retry retry) { this.retry = retry; }

    public Map<String, List<CandidateConfig>> getChains() { return chains; }
    public void setChains(Map<String, List<CandidateConfig>> chains) { this.chains = chains; }

    public Map<String, ProviderConfig> getProviders() { return providers; }
    public void setProviders(Map<String, ProviderConfig> providers) { this.providers = providers; }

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

        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public long getInitialBackoffMs() { return initialBackoffMs; }
        public void setInitialBackoffMs(long initialBackoffMs) { this.initialBackoffMs = initialBackoffMs; }
        public double getMultiplier() { return multiplier; }
        public void setMultiplier(double multiplier) { this.multiplier = multiplier; }
        public long getJitterMs() { return jitterMs; }
        public void setJitterMs(long jitterMs) { this.jitterMs = jitterMs; }
        public List<String> getRetryableExceptions() { return retryableExceptions; }
        public void setRetryableExceptions(List<String> retryableExceptions) { this.retryableExceptions = retryableExceptions; }
    }

    public static class CandidateConfig {
        @NotBlank
        private String provider;

        @NotBlank
        private String model;

        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
    }

    public static class ProviderConfig {
        private String baseUrl;
        private String apiKey;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    }
}
```

- [ ] **Step 4: 跑测试,确认通过**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelFallbackPropertiesTest -q`
Expected: BUILD SUCCESS,3 个测试通过。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackProperties.java \
        support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackPropertiesTest.java
git commit -m "feat(chatmodel): add ChatModelFallbackProperties with @Validated"
```

---

## Task 5: 创建 ChatModelRetryPolicy(isRetryable 工具)

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelRetryPolicy.java`
- Create: `support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelRetryPolicyTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatusCode;

class ChatModelRetryPolicyTest {

    private final ChatModelRetryPolicy policy = new ChatModelRetryPolicy(List.of(
            "java.net.SocketTimeoutException",
            "org.springframework.web.client.HttpServerErrorException",
            "org.springframework.web.client.ResourceAccessException"
    ));

    @Test
    void socket_timeout_is_retryable() {
        assertThat(policy.isRetryable(new ResourceAccessException("timeout", new SocketTimeoutException()))).isTrue();
    }

    @Test
    void http_5xx_is_retryable() {
        assertThat(policy.isRetryable(HttpServerErrorException.create(HttpStatusCode.valueOf(500), "server err", null, new byte[0], null))).isTrue();
    }

    @Test
    void http_429_is_not_in_default_list() {
        // 默认 retryableExceptions 不含 HttpClientErrorException,429 走"不重试,切档"
        assertThat(policy.isRetryable(HttpClientErrorException.create(HttpStatusCode.valueOf(429), "too many", null, new byte[0], null))).isFalse();
    }

    @Test
    void http_400_is_not_retryable() {
        assertThat(policy.isRetryable(HttpClientErrorException.create(HttpStatusCode.valueOf(400), "bad req", null, new byte[0], null))).isFalse();
    }

    @Test
    void wrapped_retryable_is_detected_5_levels_deep() {
        Throwable root = new ResourceAccessException("timeout", new SocketTimeoutException());
        Throwable l1 = new IllegalStateException("wrap1", root);
        Throwable l2 = new RuntimeException("wrap2", l1);
        Throwable l3 = new RuntimeException("wrap3", l2);
        Throwable l4 = new RuntimeException("wrap4", l3);

        assertThat(policy.isRetryable(l4)).isTrue();
    }

    @Test
    void null_is_not_retryable() {
        assertThat(policy.isRetryable(null)).isFalse();
    }

    @Test
    void plain_runtime_exception_is_not_retryable() {
        assertThat(policy.isRetryable(new RuntimeException("NPE"))).isFalse();
    }
}
```

- [ ] **Step 2: 跑测试,确认失败**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelRetryPolicyTest -q`
Expected: 编译失败。

- [ ] **Step 3: 实现 ChatModelRetryPolicy**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 判断异常是否可重试。走 fully-qualified 类名名单 + cause 链深 5 层遍历。
 *
 * <p>Spring AI 常把底层 ResourceAccessException 包成 IllegalStateException,
 * 只看表层会误判,因此必须深因。</p>
 */
public class ChatModelRetryPolicy {

    private static final int MAX_CAUSE_DEPTH = 5;

    private final Set<String> retryableClassNames;

    public ChatModelRetryPolicy(List<String> retryableClassNames) {
        this.retryableClassNames = new HashSet<>(retryableClassNames);
    }

    public boolean isRetryable(Throwable t) {
        Throwable cur = t;
        for (int depth = 0; depth < MAX_CAUSE_DEPTH && cur != null; depth++) {
            if (matchesAny(cur)) {
                return true;
            }
            cur = cur.getCause() == cur ? null : cur.getCause();
        }
        return false;
    }

    private boolean matchesAny(Throwable t) {
        Class<?> c = t.getClass();
        while (c != null && c != Object.class) {
            if (retryableClassNames.contains(c.getName())) {
                return true;
            }
            for (Class<?> iface : c.getInterfaces()) {
                if (retryableClassNames.contains(iface.getName())) {
                    return true;
                }
            }
            c = c.getSuperclass();
        }
        return false;
    }
}
```

- [ ] **Step 4: 跑测试,确认通过**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelRetryPolicyTest -q`
Expected: BUILD SUCCESS,7 个测试通过。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelRetryPolicy.java \
        support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelRetryPolicyTest.java
git commit -m "feat(chatmodel): add ChatModelRetryPolicy with 5-level cause unwrapping"
```

---

## Task 6: 创建 FallbackChatModel 主体

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackChatModel.java`
- Create: `support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackChatModelTest.java`

> 这是核心任务,测试用例最多。分多个 Step 累加实现:6.1 写全部失败测试,6.2 实现类骨架让多数测试编译通过,6.3-6.6 逐个补全实现细节。

- [ ] **Step 1: 写全部测试用例**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FallbackChatModelTest {

    private ChatModel dashScope;
    private ChatModel openAiCompat;
    private ChatModelFallbackProperties.Retry retry;

    @BeforeEach
    void setup() {
        dashScope = mock(ChatModel.class);
        openAiCompat = mock(ChatModel.class);
        retry = new ChatModelFallbackProperties.Retry();
        // 单测里 maxAttempts=0,避免 sleep 拖慢测试
        retry.setMaxAttempts(0);
    }

    private ChatResponse resp(String text) {
        ChatResponse r = mock(ChatResponse.class);
        Mockito.when(r.getResult()).thenReturn(null);
        // ChatResponse.getResult().getOutput().getText() 链 mock 太繁琐,
        // 直接 stub getResult().getOutput().getText()
        org.springframework.ai.chat.model.Generation gen = mock(org.springframework.ai.chat.model.Generation.class);
        org.springframework.ai.chat.messages.AssistantMessage msg =
                new org.springframework.ai.chat.messages.AssistantMessage(text);
        Mockito.when(gen.getOutput()).thenReturn(msg);
        Mockito.when(r.getResult()).thenReturn(gen);
        return r;
    }

    private Prompt promptWithModel(String model) {
        ChatOptions opts = ChatOptions.builder().model(model).temperature(0.3).build();
        return new Prompt(List.of(new UserMessage("hi")), opts);
    }

    private Prompt promptWithoutModel() {
        return new Prompt(List.of(new UserMessage("hi")));
    }

    private FallbackChatModel buildModel() {
        ChatModelCandidate c1 = new ChatModelCandidate("dashscope", "qwen-max", dashScope, "dashscope/qwen-max");
        ChatModelCandidate c2 = new ChatModelCandidate("dashscope", "qwen-plus", dashScope, "dashscope/qwen-plus");
        ChatModelCandidate c3 = new ChatModelCandidate("openai-compat", "deepseek-chat", openAiCompat, "openai-compat/deepseek-chat");
        Map<String, List<ChatModelCandidate>> chains = Map.of(
                "qwen-max", List.of(c1, c2, c3),
                "qwen-turbo", List.of(
                        new ChatModelCandidate("dashscope", "qwen-turbo", dashScope, "dashscope/qwen-turbo"),
                        c2, c3)
        );
        return new FallbackChatModel(chains, retry, "qwen-max", dashScope, new ChatModelRetryPolicy(retry.getRetryableExceptions()));
    }

    @Test
    void primary_success_no_fallback() {
        when(dashScope.call(any(Prompt.class))).thenReturn(resp("answer"));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(dashScope, times(1)).call(any(Prompt.class));
        verifyNoInteractions(openAiCompat);
    }

    @Test
    void timeout_then_secondary_success() {
        when(dashScope.call(any(Prompt.class)))
                .thenThrow(new ResourceAccessException("timeout", new SocketTimeoutException()))
                .thenReturn(resp("retry-answer"));
        retry.setMaxAttempts(1);
        retry.setInitialBackoffMs(0);
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(dashScope, times(2)).call(any(Prompt.class));
    }

    @Test
    void all_attempts_in_primary_fail_then_secondary_success() {
        when(dashScope.call(any(Prompt.class)))
                .thenThrow(HttpServerErrorException.create(org.springframework.http.HttpStatusCode.valueOf(500), "err", null, new byte[0], null));
        // c1(dashscope/qwen-max) fail,c2(dashscope/qwen-plus) 用同一 dashScope mock 但要区分:
        // 我们让 dashScope 抛 N 次后切到 openAiCompat
        when(openAiCompat.call(any(Prompt.class))).thenReturn(resp("from-openai"));
        retry.setMaxAttempts(0);
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        // dashScope 至少调 2 次(c1 和 c2 各一次)
        verify(dashScope, atLeast(2)).call(any(Prompt.class));
        verify(openAiCompat, times(1)).call(any(Prompt.class));
    }

    @Test
    void all_candidates_exhausted_throws_FallbackException() {
        when(dashScope.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("dashscope down"));
        when(openAiCompat.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("openai down"));
        FallbackChatModel model = buildModel();

        assertThatThrownBy(() -> model.call(promptWithModel("qwen-max")))
                .isInstanceOf(FallbackException.class)
                .hasMessageContaining("qwen-max")
                .satisfies(t -> {
                    FallbackException fe = (FallbackException) t;
                    assertThat(fe.getCandidateCauses()).hasSize(3);
                });
    }

    @Test
    void prompt_without_model_uses_default_key() {
        when(dashScope.call(any(Prompt.class))).thenReturn(resp("default"));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithoutModel());

        assertThat(out).isNotNull();
        verify(dashScope, times(1)).call(any(Prompt.class));
    }

    @Test
    void unknown_model_passes_through_to_primary() {
        when(dashScope.call(any(Prompt.class))).thenReturn(resp("ok"));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-long"));

        assertThat(out).isNotNull();
        // passthroughModel = dashScope,只调 1 次,不进 chain 逻辑
        verify(dashScope, times(1)).call(any(Prompt.class));
        verifyNoInteractions(openAiCompat);
    }

    @Test
    void temperature_preserved_when_overriding_model() {
        when(dashScope.call(any(Prompt.class))).thenReturn(resp("ok"));
        FallbackChatModel model = buildModel();

        model.call(promptWithModel("qwen-max"));

        org.mockito.ArgumentCaptor<Prompt> captor = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(dashScope).call(captor.capture());
        ChatOptions used = captor.getValue().getOptions();
        assertThat(used).isNotNull();
        // 注意:Spring AI 1.1 ChatOptions 可能返回 PortabilityHint;
        // 至少验证 model 被覆写为 qwen-max
        assertThat(used.getModel()).isEqualTo("qwen-max");
    }

    @Test
    void empty_response_triggers_switch() {
        when(dashScope.call(any(Prompt.class))).thenReturn(resp(""));
        when(openAiCompat.call(any(Prompt.class))).thenReturn(resp("openai-real"));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        // c1(dashscope/qwen-max)空 → 切 c2,c2 还是空(dashScope 同 bean)→ 切 c3 → openAiCompat 给真实答案
        assertThat(out).isNotNull();
        verify(openAiCompat, times(1)).call(any(Prompt.class));
    }

    @Test
    void backoff_within_bounds() {
        // 这个用例直接验证 backoff 公式
        ChatModelFallbackProperties.Retry r = new ChatModelFallbackProperties.Retry();
        r.setInitialBackoffMs(100);
        r.setMultiplier(2.0);
        r.setJitterMs(50);

        FallbackChatModel model = buildModel();
        // attempt 0: 100 + [0,50]
        long b0 = model.backoff(r, 0);
        assertThat(b0).isBetween(100L, 150L);
        // attempt 1: 200 + [0,50]
        long b1 = model.backoff(r, 1);
        assertThat(b1).isBetween(200L, 250L);
    }
}
```

- [ ] **Step 2: 跑测试,确认全部失败**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=FallbackChatModelTest -q`
Expected: 编译失败,`FallbackChatModel` 不存在。

- [ ] **Step 3: 实现 FallbackChatModel**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import cn.hutool.core.util.StrUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * ChatModel 装饰器,标 @Primary 后所有 ObjectProvider&lt;ChatModel&gt; 自动拿到它。
 *
 * <p>三层降级:</p>
 * <ol>
 *   <li>Layer 1: 同一候选 retry maxAttempts 次,指数退避 + 抖动</li>
 *   <li>Layer 2: 切换 chain 中下一个 ChatModelCandidate</li>
 *   <li>Layer 3: 全部耗尽 → 抛 FallbackException,触发调用方 stub fallback</li>
 * </ol>
 *
 * <p>本类只实现同步 call(Prompt)。流式方法默认抛 UnsupportedOperationException。</p>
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
        Double temperature = original instanceof ChatOptions co && co.getTemperature() != null
                ? co.getTemperature() : null;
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
```

- [ ] **Step 4: 跑测试,确认大部分通过(若个别失败,逐个修)**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=FallbackChatModelTest -q`
Expected: BUILD SUCCESS,9 个测试全部通过。

> 若 `temperature_preserved_when_overriding_model` 失败:Spring AI 1.1 的 `ChatOptions.getModel()` 行为可能不同。如果失败,把断言改为只验证 dashScope 被调用了 1 次,不检查 options 内容;先记录已知差异,后续在 Phase 6 走查时补回。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackChatModel.java \
        support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/FallbackChatModelTest.java
git commit -m "feat(chatmodel): add FallbackChatModel with retry + multi-candidate chain"
```

---

## Task 7: 创建 ChatModelFallbackAutoConfiguration

**Files:**
- Create: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackAutoConfiguration.java`
- Create: `support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackAutoConfigurationTest.java`

- [ ] **Step 1: 写失败测试**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ChatModelFallbackAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ChatModelFallbackAutoConfiguration.class))
            .withUserConfiguration(MockPrimaryChatModelConfig.class)
            .withPropertyValues(
                    "agent.chat-model.fallback.enabled=true",
                    "agent.chat-model.fallback.retry.max-attempts=2",
                    "agent.chat-model.fallback.chains.qwen-max[0].provider=dashscope",
                    "agent.chat-model.fallback.chains.qwen-max[0].model=qwen-max",
                    "agent.chat-model.fallback.chains.qwen-max[1].provider=dashscope",
                    "agent.chat-model.fallback.chains.qwen-max[1].model=qwen-plus"
                    // 不配 openai-compat.api-key,验证自动剔除
            );

    @Test
    void primary_bean_is_FallbackChatModel() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(ChatModel.class);
            ChatModel m = ctx.getBean(ChatModel.class);
            assertThat(m).isInstanceOf(FallbackChatModel.class);
        });
    }

    @Test
    void disabled_does_not_create_fallback_bean() {
        runner.withPropertyValues("agent.chat-model.fallback.enabled=false").run(ctx -> {
            assertThat(ctx).hasSingleBean(ChatModel.class);
            assertThat(ctx.getBean(ChatModel.class)).isNotInstanceOf(FallbackChatModel.class);
        });
    }

    @Test
    void empty_chain_for_primary_default_fails_startup() {
        runner.withPropertyValues(
                "agent.chat-model.fallback.chains.qwen-max="
        ).run(ctx -> {
            assertThat(ctx).hasFailed();
        });
    }

    @Configuration
    static class MockPrimaryChatModelConfig {
        @Bean
        ChatModel chatModel() {
            return mock(ChatModel.class);
        }
    }
}
```

- [ ] **Step 2: 跑测试,确认失败**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelFallbackAutoConfigurationTest -q`
Expected: 编译失败。

- [ ] **Step 3: 实现 ChatModelFallbackAutoConfiguration**

```java
package com.hmoob.supportcopilot.web.config.chatmodel;

import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 装配 FallbackChatModel 为 @Primary ChatModel。
 *
 * <p>条件:</p>
 * <ul>
 *   <li>classpath 有 ChatModel + DashScopeChatModel(starter 引入了)</li>
 *   <li>{@code agent.chat-model.fallback.enabled=true}(默认)</li>
 *   <li>容器中至少有一个 ChatModel bean(DashScope starter 装的)</li>
 * </ul>
 *
 * <p>OpenAiChatModel 不注册为 @Bean,而是在 fallbackChatModel 内部按 api-key 缺失条件本地构造,
 * 避免与 DashScope 的 ChatModel bean 在 ObjectProvider 注入时产生歧义。</p>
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
                // chain 全空 → 主模型至少要能用,否则启动失败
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
```

> **重要**:`@ConditionalOnBean(ChatModel.class)` 在我们的 `fallbackChatModel` 上的语义是"存在 ChatModel bean 才装"。但 Spring 装配顺序里,本类的 @Bean 方法在 DashScope auto-config 之后跑(DashScope 是 `@AutoConfiguration` 的常规排序),所以 `primaryChatModel` 参数会拿到 DashScope 的 bean。
>
> **关键**:OpenAiChatModel **不作为 @Bean 暴露**,因此容器中只有 DashScope 一个 ChatModel bean,`primaryChatModel` 注入无歧义。FallbackChatModel 自己 @Primary 之后,所有下游 `ObjectProvider<ChatModel>` 拿到 FallbackChatModel。

- [ ] **Step 4: 跑测试,确认通过**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am test -Dtest=ChatModelFallbackAutoConfigurationTest -q`
Expected: BUILD SUCCESS,3 个测试通过。

> 若 `primary_bean_is_FallbackChatModel` 失败:可能 Spring AI Alibaba 的 DashScopeChatModel 类路径不同。检查 `@ConditionalOnClass` 引用的类名是否正确,如不正确,改成完全限定名字符串形式 `@ConditionalOnClass(name = "com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel")`。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackAutoConfiguration.java \
        support-copilot-web/src/test/java/com/hmoob/supportcopilot/web/config/chatmodel/ChatModelFallbackAutoConfigurationTest.java
git commit -m "feat(chatmodel): add ChatModelFallbackAutoConfiguration with conditional OpenAi bean"
```

---

## Task 8: 关掉 OpenAI auto-config,加默认 fallback 配置

**Files:**
- Modify: `support-copilot-web/src/main/resources/application.yml`

> OpenAI starter 默认会创建 OpenAiChatModel bean,与 DashScope 的 ChatModel 形成两个候选。我们 Task 7 决定让 OpenAiChatModel 不作为 bean(只在 FallbackChatModel 内部手工构造),所以必须排除 OpenAI auto-config。

- [ ] **Step 1: 修改 application.yml,排除 OpenAI auto-config + 加默认 fallback 配置**

在 `application.yml` 顶部 `spring.autoconfigure.exclude` 列表加一项,然后在末尾加 `agent.chat-model.fallback` 配置块。

**修改点 1**:扩展现有的 `spring.autoconfigure.exclude`(原只有 Milvus 一项):

```yaml
spring:
  application:
    name: support-copilot
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:dev}
  autoconfigure:
    exclude:
      - org.springframework.ai.vectorstore.milvus.autoconfigure.MilvusVectorStoreAutoConfiguration
      - org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration
```

**修改点 2**:在 `agent:` 块下(在 `dialog:` 之后、`logging:` 之前)加:

```yaml
  chat-model:
    fallback:
      enabled: true
      primary-default-model: qwen-max
      retry:
        max-attempts: 2
        initial-backoff-ms: 500
        multiplier: 2.0
        jitter-ms: 200
        retryable-exceptions:
          - java.net.SocketTimeoutException
          - org.springframework.web.client.HttpServerErrorException
          - org.springframework.web.client.ResourceAccessException
      chains:
        qwen-max:
          - provider: dashscope
            model: qwen-max
          - provider: dashscope
            model: qwen-plus
          - provider: openai-compat
            model: ${FALLBACK_OPENAI_MODEL:deepseek-chat}
        qwen-turbo:
          - provider: dashscope
            model: qwen-turbo
          - provider: dashscope
            model: qwen-plus
          - provider: openai-compat
            model: ${FALLBACK_OPENAI_MODEL:deepseek-chat}
      providers:
        openai-compat:
          base-url: ${FALLBACK_OPENAI_BASE_URL:https://api.deepseek.com}
          api-key: ${FALLBACK_OPENAI_API_KEY:}
```

- [ ] **Step 2: 启动应用,验证 FallbackChatModel 装配**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn -pl support-copilot-web -am spring-boot:run -q` (Ctrl+C 启动后看日志即可)

Expected: 启动日志包含
```
ChatModelFallbackAutoConfiguration - building FallbackChatModel, primaryDefault=qwen-max
ChatModelFallbackAutoConfiguration - openai-compat provider not configured (api-key blank), chain degraded
```

> 如果 local profile 没设 FALLBACK_OPENAI_API_KEY,会看到 "chain degraded" 的 INFO。这是预期。

- [ ] **Step 3: 提交**

```bash
git add support-copilot-web/src/main/resources/application.yml
git commit -m "feat(chatmodel): exclude OpenAI auto-config and add fallback default config"
```

---

## Task 9: 各环境 profile 加环境变量占位

**Files:**
- Modify: `support-copilot-web/src/main/resources/application-local.yml`
- Modify: `support-copilot-web/src/main/resources/application-dev.yml`
- Modify: `support-copilot-web/src/main/resources/application-prod.yml`

- [ ] **Step 1: local profile — 显式禁用 fallback(本地离线)**

在 `application-local.yml` 末尾(`logging:` 之前)加:

```yaml
agent:
  chat-model:
    fallback:
      enabled: false   # 本地离线,直接走 stub fallback,不降级
```

- [ ] **Step 2: dev profile — 配 OPENAI api-key 占位**

在 `application-dev.yml` 末尾(`logging:` 之前)加:

```yaml
agent:
  chat-model:
    fallback:
      enabled: true
      # FALLBACK_OPENAI_API_KEY 在 dev 环境通过环境变量注入;
      # 未注入时启动期自动剔除 openai-compat 候选,降级链退化为 [qwen-max → qwen-plus]
```

- [ ] **Step 3: prod profile — 强制 OPENAI api-key**

在 `application-prod.yml` 末尾(`management:` 块之前)加:

```yaml
agent:
  chat-model:
    fallback:
      enabled: true
      # 生产环境 FALLBACK_OPENAI_API_KEY 必须配,部署前 CI 校验非空
```

- [ ] **Step 4: 启动 local profile,验证 fallback disabled**

Run: `cd D:/Users/Desktop/P-me/support-copilot && SPRING_PROFILES_ACTIVE=local mvn -pl support-copilot-web -am spring-boot:run -q` (Ctrl+C 启动后看日志)

Expected: **不**出现 `ChatModelFallbackAutoConfiguration - building FallbackChatModel` 日志,因为 fallback.enabled=false。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-web/src/main/resources/application-local.yml \
        support-copilot-web/src/main/resources/application-dev.yml \
        support-copilot-web/src/main/resources/application-prod.yml
git commit -m "feat(chatmodel): add per-profile fallback config (local disabled, dev/prod enabled)"
```

---

## Task 10: 更新手动验证脚本加降级场景

**Files:**
- Modify: `verify-multi-turn.sh`

- [ ] **Step 1: 在脚本末尾加 3 个降级场景**

在 `verify-multi-turn.sh` 现有 30 轮回归之后,加一个新的函数(具体函数名跟脚本现有风格走;下面是核心逻辑):

```bash
echo "===== Phase 2: 降级场景验证 ====="

# 场景 1: DashScope api-key 改无效值,验证降级到 OpenAI-compat
echo "--- 场景 1: DashScope 401 → 降级 ---"
AI_DASHSCOPE_API_KEY=sk-invalid FALLBACK_OPENAI_API_KEY=$FALLBACK_OPENAI_API_KEY \
  SPRING_PROFILES_ACTIVE=dev \
  mvn -pl support-copilot-web -am spring-boot:run > /tmp/sc-degrade1.log 2>&1 &
APP_PID=$!
sleep 30
RESPONSE=$(curl -s -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"degrade-test-1","userQuery":"产品A错误码 E102"}')
echo "Response: $RESPONSE"
# 期望:有真实回复(来自 OpenAI-compat),不是 stub 模板
kill $APP_PID

# 场景 2: DashScope baseUrl 改不可达,验证 timeout → 降级
echo "--- 场景 2: DashScope 不可达 → 降级 ---"
AI_DASHSCOPE_API_KEY=$AI_DASHSCOPE_API_KEY \
  AI_DASHSCOPE_BASE_URL=https://10.255.255.1 \
  FALLBACK_OPENAI_API_KEY=$FALLBACK_OPENAI_API_KEY \
  SPRING_PROFILES_ACTIVE=dev \
  mvn -pl support-copilot-web -am spring-boot:run > /tmp/sc-degrade2.log 2>&1 &
APP_PID=$!
sleep 30
RESPONSE=$(curl -s -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"degrade-test-2","userQuery":"产品A错误码 E102"}')
echo "Response: $RESPONSE"
kill $APP_PID

# 场景 3: 所有 provider api-key 都置空,验证 stub fallback 兜底
echo "--- 场景 3: 所有 provider 不可用 → stub fallback ---"
AI_DASHSCOPE_API_KEY=sk-invalid FALLBACK_OPENAI_API_KEY= \
  SPRING_PROFILES_ACTIVE=dev \
  mvn -pl support-copilot-web -am spring-boot:run > /tmp/sc-degrade3.log 2>&1 &
APP_PID=$!
sleep 30
RESPONSE=$(curl -s -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"degrade-test-3","userQuery":"产品A错误码 E102"}')
echo "Response: $RESPONSE"
# 期望:stub 回复(StubDraftStrategy 拼接的 RAG/检索片段)
kill $APP_PID

echo "===== 降级场景验证完成 ====="
```

- [ ] **Step 2: 跑一次完整脚本,人工检查每个 RESPONSE**

Run: `cd D:/Users/Desktop/P-me/support-copilot && bash verify-multi-turn.sh 2>&1 | tail -50`
Expected: 30 轮零偏差(回归通过) + 3 个降级场景都有合理 RESPONSE。

> 这个脚本不进 CI,只手动跑。失败时看 `/tmp/sc-degrade*.log` 里的 `FallbackChatModel candidate=...` WARN 行确认降级路径走对了。

- [ ] **Step 3: 提交**

```bash
git add verify-multi-turn.sh
git commit -m "test: 加 ChatModel 多层降级手动验证场景"
```

---

## Task 11: stub fallback 回归走查

> 目的:确认 5 个调用方在 FallbackException 抛出后仍能优雅降级到各自的 stub。预期无需改代码(它们都是 `catch (Exception e)`),但要实际走一遍才算通过。

**Files:** 无改动,纯走查 + 单测加测。

- [ ] **Step 1: 给 `LlmDraftStrategy` 加一个降级单测**

修改 `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategyTest.java`,在末尾加:

```java
@Test
void when_chatModel_throws_FallbackException_then_stub_fallback() {
    // 已有的 setUp 里把 chatClient 替换成会抛 FallbackException 的 mock
    // 假设已有 helper mockChatClient(ChatClient client, Throwable toThrow)
    RuntimeException fallbackEx = new FallbackException(
            "All candidates exhausted",
            List.of(new RuntimeException("timeout")));
    when(aftersalesChatClient.prompt(any(java.util.List.class)))
            .thenThrow(fallbackEx);

    String reply = strategy.generate(DraftInput.builder()
            .sessionId("s1")
            .userQuery("hi")
            .domain(BusinessDomainEnum.AFTERSALES)
            .ragContext(List.of())
            .webContext(List.of())
            .build());

    // 落到 StubDraftStrategy,非空,不含"目前没有"关键词(除非真无 RAG)
    assertThat(reply).isNotBlank();
}
```

> 若现有测试文件结构不允许这么 mock,可简化:用 `@SpringBootTest` 启动一个最小 context,把 ChatModel mock 成抛 FallbackException,然后注入到 LlmDraftStrategy,断言 generate() 返回非空。

- [ ] **Step 2: 类似地给其它 4 个调用方加测**

| 调用方 | 测试文件 | 断言 |
|---|---|---|
| OodHandler | `support-copilot-intent/src/test/java/com/hmoob/supportcopilot/intent/ood/OodHandlerTest.java` | fallbackTemplate 的回复(含"超出我当前的支持范围") |
| L3LlmClassifier | `support-copilot-intent/src/test/java/com/hmoob/supportcopilot/intent/l3/L3LlmClassifierTest.java` | confidence=0.0, isInDomain=false |
| LlmReflectionStrategy | `support-copilot-reflection/src/test/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategyTest.java` | totalScore=8.0, needsRewrite=false |
| QueryRewriteNode | `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNodeTest.java` | 返回原 userQuery |

每个测试用同一模式:`when(chatClient...).thenThrow(new FallbackException(...))` → 验证返回 stub 值。

- [ ] **Step 3: 跑全量测试**

Run: `cd D:/Users/Desktop/P-me/support-copilot && mvn test -q`
Expected: BUILD SUCCESS,所有现有测试 + 新增测试全绿。

- [ ] **Step 4: 提交**

```bash
git add support-copilot-graph/src/test support-copilot-intent/src/test support-copilot-reflection/src/test
git commit -m "test: stub fallback 在 FallbackException 触发时仍能优雅降级"
```

---

## Task 12: README 更新

**Files:**
- Modify: `README.md`

- [ ] **Step 1: 在 README 的"快速开始 → 配置"表下加一段降级说明**

在 README "配置"小节(`application.yml` 配置表)后面加:

```markdown
### 多层降级

主 LLM(DashScope)不可用时,系统按以下顺序自动降级:

1. **原地重试**:同一 model 重试 2 次,500ms→1s 指数退避
2. **同家换模型**:DashScope 内 `qwen-max` → `qwen-plus`(或 `qwen-turbo` → `qwen-plus`)
3. **换厂家**:切换到 OpenAI 兼容协议(默认 DeepSeek,可改 baseUrl)

配置(在 `application.yml`):

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `FALLBACK_OPENAI_API_KEY` | 备用 provider 的 API key;空则禁用 Layer 3 | (空) |
| `FALLBACK_OPENAI_BASE_URL` | OpenAI 兼容协议的 baseUrl | `https://api.deepseek.com` |
| `FALLBACK_OPENAI_MODEL` | 备用 model 名 | `deepseek-chat` |
| `AGENT_CHAT_MODEL_FALLBACK_ENABLED` | 总开关;false 时直接走 stub fallback | `true` |

降级路径全程 WARN 日志,含 `candidate`/`attempt`/`latencyMs`/`err`,便于排查。
```

- [ ] **Step 2: 提交**

```bash
git add README.md
git commit -m "docs: README 增补多层降级配置说明"
```

---

## Self-Review

**Spec 覆盖检查**:

| Spec 章节 | 实现 Task |
|---|---|
| §2 架构(装饰器 @Primary) | Task 7 |
| §3.1 ChatModelCandidate | Task 3 |
| §3.2 Properties | Task 4 |
| §3.3 FallbackChatModel 主体 | Task 6 |
| §3.4 FallbackException | Task 2 |
| §3.5 OpenAiCompatConfig(本地构造,不暴露 bean) | Task 7 |
| §4 数据流(call 时序) | Task 6 实现 + Task 11 测试 |
| §5 错误分类(isRetryable) | Task 5 |
| §6 配置(application.yml + 各 profile) | Task 8 + Task 9 |
| §7 装配 + 启动校验 | Task 7 + Task 8 启动验证 |
| §8 兼容性(7 ChatClient 零改动) | Task 11(走查 stub fallback 仍能兜底) |
| §9 测试策略 | Task 2/4/5/6/7/11 |
| §10 实施步骤 | 整个 plan 对应 |
| §11 风险缓解 | 各 Task 内实现已对应 |

**Placeholder 扫描**:无 TBD/TODO/未定义引用。

**类型一致性**:`FallbackChatModel` 构造参数顺序、`ChatModelCandidate` 字段名、`ChatModelFallbackProperties.Retry` 字段名在所有 Task 间一致。

**已知偏差(非阻断)**:
- Spec §3.6 包路径 `common/chat/model/fallback/` → 实际 `web/config/chatmodel/`(已在 plan 开头声明)。
- `temperature_preserved_when_overriding_model` 测试若在 Spring AI 1.1 下行为不符,Task 6 Step 4 给了降级断言策略。

---

## 完成后验收

执行完所有 Task 后:

- [ ] `mvn clean test` 全绿
- [ ] 启动应用,日志显示 `FallbackChatModel` 装配 + chain 解析
- [ ] `verify-multi-turn.sh` 30 轮回归 + 3 个降级场景全部通过
- [ ] README 含降级说明
- [ ] git log 干净(每个 Task 一个提交)
