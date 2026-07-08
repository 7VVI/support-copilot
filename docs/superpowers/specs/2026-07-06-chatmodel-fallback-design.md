# ChatModel 多层降级设计

> 日期:2026-07-06
> 状态:Draft → 待用户 Review
> 范围:全 7 个 ChatClient(draft / OOD / intent / reflection / queryRewrite / aftersales / tech / product)的 LLM 调用主链失败时,自动按"原地重试 → 切同家不同模型 → 切厂家"三层降级。

---

## 1. 背景与目标

### 1.1 现状

- 7 个 ChatClient 共享 **1 个** DashScope `ChatModel` bean(Spring AI Alibaba starter 装配),按 `ChatOptions.model` 区分主回复(`qwen-max`)和意图识别(`qwen-turbo`)。
- 每个 ChatClient 调用 `.call()` 同步发起,**无重试,无模型切换**。
- 失败时各调用方各自的 try/catch 直接落到 stub fallback:
  - `LlmDraftStrategy` → `StubDraftStrategy`
  - `OodHandler` → 模板回复
  - `L3LlmClassifier` → 低置信度默认(`confidence=0.0, isInDomain=false`)
  - `LlmReflectionStrategy` → passthrough(`score=8.0, needsRewrite=false`)
  - `QueryRewriteNode` → 原 query passthrough

### 1.2 目标

主模型不可用时,**在落到 stub fallback 之前**先按下面三层降级链抢救一次:

```
Layer 1: 原地重试(同一 model,2 次重试,500ms→1s 指数退避 + 抖动)
Layer 2: 切同家不同模型(DashScope 内:qwen-max → qwen-plus)
Layer 3: 切厂家(DashScope → OpenAI 兼容协议,自填 baseUrl/apiKey)
全炸 → 抛 FallbackException → 触发现有 stub fallback
```

### 1.3 非目标(YAGNI)

| 不做 | 理由 |
|---|---|
| 熔断器(Resilience4j CircuitBreaker) | 单实例客服 QPS 不高,雪崩风险低 |
| 流式降级(`StreamingChatModel`) | 当前 LLM 调用全部同步 |
| Micrometer 指标导标 | 未接 Prometheus/Grafana |
| 动态配置热更新 | chain 改动频率低 |
| 跨候选并发赛跑(hedged request) | 浪费 token |
| 按 ChatClient 维度独立配 chain | 现有 7 个 ChatClient 走 2 条 chain 够用 |
| 业务侧暴露降级状态给前端 | 用户不应感知"用的是哪个模型" |

---

## 2. 架构总览

```
                           ┌──────────────────────────────────────┐
                           │   ChatClientConfiguration (7 个 bean)│
                           │   chatClientAftersales / Tech /      │
                           │   Product / Reflection / QueryRewrite│
                           │   / Ood / Intent                     │
                           └────────────────┬─────────────────────┘
                                            │ builder(chatModel)
                                            ▼
                           ┌──────────────────────────────────────┐
                           │  FallbackChatModel  (@Primary)       │
                           │  implements ChatModel                │
                           │                                      │
                           │  call(Prompt):                       │
                           │   1. resolveChain(prompt, modelKey)  │
                           │   2. for each CandidateModel:        │
                           │        retry 2 次 → 失败累积         │
                           │        成功 → log + return           │
                           │   3. 全失败 → 抛 FallbackException   │
                           └────┬──────────────┬─────────────┬────┘
                                │              │             │
                                ▼              ▼             ▼
                  ┌─────────────────┐ ┌──────────────────┐ ┌─────────────────┐
                  │ DashScopeChat   │ │ DashScopeChat    │ │ OpenAiChat      │
                  │ Model (qwen-max)│ │ Model (qwen-plus)│ │ Model (openai-  │
                  │                 │ │                  │ │ compat baseUrl) │
                  │ 同一 bean,     │ │ 同一 bean,      │ │ 新建 bean,      │
                  │ options override│ │ options override │ │ 缺 api-key 不装 │
                  └─────────────────┘ └──────────────────┘ └─────────────────┘
```

### 关键设计决定

1. **同一个 DashScope `ChatModel` bean 服务多档**:`qwen-max` 和 `qwen-plus` 共用 bean,只在调用时用 `ChatOptions.builder().model(X)` 覆写 model 名。第三档(OpenAI-compat)是独立 bean。
2. **`FallbackChatModel` 标 `@Primary`**:所有 `ObjectProvider<ChatModel>` 自动拿到它,7 个 ChatClient 零改动。原 DashScope bean 按具体类型/`@Qualifier` 注入避开 primary。
3. **openai-compat 缺 api-key 不阻断启动**:该档自动从 chain 末尾移除,降级链退化为 `[primary → secondary]`,日志一行 INFO 提示。
4. **不重写流式**:`ChatModel` 接口只强制 `call(Prompt)`,装饰器只实现同步方法。

---

## 3. 组件清单

新增 6 个类,放在 `support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/chat/model/fallback/`。

### 3.1 `ChatModelCandidate`(record)

```java
public record ChatModelCandidate(
    String provider,        // "dashscope" | "openai-compat"
    String model,           // "qwen-max" | "qwen-plus" | "deepseek-chat" | ...
    ChatModel chatModel,    // 实际 delegate
    String label            // "dashscope/qwen-max",用于日志
) {}
```

### 3.2 `ChatModelFallbackProperties`

```java
@Validated
@ConfigurationProperties("agent.chat-model.fallback")
public class ChatModelFallbackProperties {
    private boolean enabled = true;

    @Valid @NotNull
    private Retry retry = new Retry();

    @Valid
    private Map<String, List<CandidateConfig>> chains = new HashMap<>();

    @Valid
    private Map<String, ProviderConfig> providers = new HashMap<>();

    @NotBlank
    private String primaryDefaultModel = "qwen-max";

    // —— 嵌套 ——

    public static class Retry {
        @Min(0) @Max(5)
        private int maxAttempts = 2;             // 每档候选最多重试次数(不含首次)

        @Min(0)
        private long initialBackoffMs = 500;

        @Min(1.0)
        private double multiplier = 2.0;         // 指数退避:500ms → 1s → 2s

        @Min(0)
        private long jitterMs = 200;             // 退避抖动上限

        @NotEmpty
        private List<String> retryableExceptions = List.of(
            "java.net.SocketTimeoutException",
            "org.springframework.web.client.HttpServerErrorException",
            "org.springframework.web.client.ResourceAccessException"
        );
    }

    public static class CandidateConfig {
        @NotBlank private String provider;       // "dashscope" | "openai-compat"
        @NotBlank private String model;
    }

    public static class ProviderConfig {
        private String baseUrl;                  // openai-compat 必填
        private String apiKey;                   // 空 → 该 provider 禁用
    }
}
```

### 3.3 `FallbackChatModel`

```java
@Slf4j
public class FallbackChatModel implements ChatModel {

    private final Map<String, List<ChatModelCandidate>> chains;  // key = model name
    private final ChatModelFallbackProperties.Retry retryConfig;
    private final String primaryDefaultModel;
    private final ChatModel passthroughModel;                     // 兜底:未知 model 时直接调

    @Override
    public ChatResponse call(Prompt prompt) {
        String modelKey = resolveModelKey(prompt);
        List<ChatModelCandidate> chain = chains.get(modelKey);
        if (chain == null || chain.isEmpty()) {
            log.warn("No fallback chain for model {}, passthrough to primary", modelKey);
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
                    if (i > 0 || attempt > 0) {
                        log.warn("Fallback recovered at candidate={} attempt={} latencyMs={}",
                                c.label(), attempt, (System.nanoTime() - t0) / 1_000_000);
                    }
                    if (isEmptyContent(resp)) {
                        // 200 但内容空 → 视为非重试失败,切下一档
                        log.warn("Candidate {} returned empty content, switching", c.label());
                        break;
                    }
                    return resp;
                } catch (Throwable e) {
                    causes.add(e);
                    if (!isRetryable(e) || attempt == retryConfig.getMaxAttempts()) {
                        log.warn("Candidate {} exhausted at attempt {}, err={}",
                                c.label(), attempt, e.toString());
                        break;  // 跳下一档
                    }
                    sleep(backoff(attempt));
                }
            }
        }
        throw new FallbackException("All candidates exhausted for model=" + modelKey, causes);
    }

    // —— 私有辅助 ——
    private String resolveModelKey(Prompt p) { /* prompt.options.model 非空用它,否则 primaryDefaultModel */ }
    private Prompt withModel(Prompt p, String model) {
        // 仅透传 temperature;其它选项(topP/maxTokens 等)不复制。
        // 现有 7 个 ChatClient 只设 temperature,足够;未来加新 option 时扩展此方法。
    }
    private boolean isRetryable(Throwable e) { /* 走 retryableExceptions 名单 + cause 链深 5 层 */ }
    private boolean isEmptyContent(ChatResponse resp) { /* resp == null 或 output.text 空 */ }
    private long backoff(int attempt) { /* initialBackoffMs * multiplier^attempt + rand(jitter) */ }
    private void sleep(long ms) { /* 受中断唤醒 */ }
}
```

### 3.4 `FallbackException`

```java
public class FallbackException extends RuntimeException {
    private final transient List<Throwable> candidateCauses;

    public FallbackException(String msg, List<Throwable> causes) {
        super(msg, causes.isEmpty() ? null : causes.get(causes.size() - 1));
        this.candidateCauses = causes;
    }

    public List<Throwable> getCandidateCauses() { return candidateCauses; }
}
```

### 3.5 `OpenAiCompatConfig` & 装配

`ChatModelFallbackAutoConfiguration` 负责按 properties 手工 `new OpenAiChatModel(...)`,不依赖 starter 的 auto-config(避免与 DashScope 的 ChatModel bean 冲突)。

### 3.6 包结构

```
support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/chat/model/fallback/
├── FallbackChatModel.java
├── FallbackException.java
├── ChatModelCandidate.java
├── ChatModelFallbackProperties.java
├── ChatModelFallbackAutoConfiguration.java
└── OpenAiCompatConfig.java
```

---

## 4. 数据流 —— 一次完整调用

以 `chatClientAftersales.prompt(messages).call()` 为例(默认 options 含 `model=qwen-max`):

```
1. ChatClient.prompt(messages) 构造 Prompt
   Prompt.options = {model: "qwen-max", temperature: 0.3}
       │
       ▼
2. ChatClient 内部调 chatModel.call(prompt)
   chatModel 实际是 FallbackChatModel(@Primary)
       │
       ▼
3. FallbackChatModel.call(Prompt):
   a. resolveModelKey(prompt):
      - prompt.options.model 非空 → "qwen-max"
      - 为空 → primaryDefaultModel(默认 qwen-max)
   b. chains.get("qwen-max") → [C1, C2, C3]
      C1 = dashscope/qwen-max   (主档)
      C2 = dashscope/qwen-plus  (Layer 2: 同家换模型)
      C3 = openai-compat/X      (Layer 3: 换厂家)
   c. for i in 0..chain.size()-1:
        CandidateModel c = chain[i]
        Prompt overridden = withModel(prompt, c.model)
        for attempt in 0..retry.maxAttempts:
          try:
            resp = c.chatModel().call(overridden)
            if (i>0 || attempt>0) log recovered
            return resp
          catch e:
            if !isRetryable(e) || attempt==maxAttempts:
              log candidate exhausted
              break  // 跳下一档
            sleep(backoff(attempt) + jitter)
   d. 全失败 → throw new FallbackException("...", causes)
       │
       ▼
4. 异常向上抛到调用方(LlmDraftStrategy / OodHandler / 等)
       │
       ▼
5. 调用方现有 try/catch → stub fallback
   - LlmDraftStrategy → StubDraftStrategy.generate
   - OodHandler       → fallbackTemplate
   - L3LlmClassifier  → 低置信度默认
   - LlmReflection    → passthrough (8.0)
   - QueryRewriteNode → userQuery passthrough
```

### 关键细节

**`resolveModelKey` 的兜底**:7 个 ChatClient 里只有 `chatClientIntent` 显式设 `model=qwen-turbo`,其它 6 个没设 —— 它们依赖 DashScope starter 的 `spring.ai.dashscope.model: qwen-max`。`FallbackChatModel` 在 prompt 没 model 时读 `primaryDefaultModel`(`qwen-max`)作为 key。

**风险与日志**:如果未来加一个 ChatClient 显式指定 model(如 `qwen-long`)但 properties 没对应 chain,行为是"fallback disabled for this model" —— 直接走 `passthroughModel` 调一次,WARN 一行(每次调用都打,直到补配置)。

---

## 5. 错误分类

`isRetryable(Throwable)` 走 `retryableExceptions` 名单 + cause 链深 5 层遍历。

| 错误类型 | 重试? | 切下一档? | 备注 |
|---|---|---|---|
| `ResourceAccessException`(含 `SocketTimeoutException`) | ✅ | (重试用完后)✅ | 网络/超时 |
| `HttpServerErrorException`(5xx) | ✅ | ✅ | 服务端错 |
| `HttpClientErrorException.TooManyRequests`(429) | ✅ | ✅ | 限流 |
| `HttpClientErrorException`(4xx 非 429) | ❌ | ✅ | 参数错,重试无意义,下个 provider 可能能处理 |
| 内容过滤(`BlockException`) | ❌ | ❌ | 同输入同结果,直接抛 |
| `EmptyResponseException`(自定义,空内容) | ❌ | ✅ | 不同 provider 解析路径不同 |
| `JsonProcessingException` 等解析错 | ❌ | ✅ | 同上 |
| 其它 `RuntimeException` | ❌ | ❌ | NPE/编程错误直接抛上层 |

判定细节:Spring AI 的异常封装常是 `IllegalStateException` 包 `ResourceAccessException`,只看表层会误判 —— **必须深因 5 层**。

---

## 6. 配置

### 6.1 `application.yml`(默认结构,共用)

```yaml
agent:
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
          api-key: ${FALLBACK_OPENAI_API_KEY:}      # 空 → 启动时从 chain 剔除
```

### 6.2 各环境 profile

| 文件 | 改动 |
|---|---|
| `application.yml` | 加默认结构,api-key 占位空 |
| `application-local.yml` | 本地离线:可设 `agent.chat-model.fallback.enabled=false`,直接走 stub |
| `application-dev.yml` | `FALLBACK_OPENAI_API_KEY` 用环境变量注入;默认空时降级链退化为 `[qwen-max → qwen-plus]` |
| `application-prod.yml` | 生产环境必须配 `FALLBACK_OPENAI_API_KEY`,启动前 CI 校验非空 |

---

## 7. 装配与启动校验

### 7.1 `ChatModelFallbackAutoConfiguration`

```java
@AutoConfiguration
@ConditionalOnClass(ChatModel.class)
@ConditionalOnProperty(prefix = "agent.chat-model.fallback", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(ChatModelFallbackProperties.class)
public class ChatModelFallbackAutoConfiguration {

    @Bean("fallbackChatModel")
    @Primary
    @ConditionalOnBean(DashScopeChatModel.class)  // 主模型存在才装(按类型,不依赖 bean 名)
    public ChatModel fallbackChatModel(
            DashScopeChatModel dashScope,
            ChatModelFallbackProperties props) {

        // 1. 条件构造 OpenAiChatModel(api-key 非空才建)
        OpenAiChatModel openAiCompat = buildOpenAiCompatIfConfigured(props);

        // 2. 解析 chains:yml config → ChatModelCandidate 列表
        Map<String, List<ChatModelCandidate>> chains = resolveChains(props, dashScope, openAiCompat);

        // 3. 校验每条 chain 至少 1 个 candidate
        chains.forEach((k, v) -> {
            if (v.isEmpty()) throw new IllegalStateException("chain " + k + " is empty after resolution");
        });

        return new FallbackChatModel(chains, props.getRetry(), props.getPrimaryDefaultModel(), dashScope);
    }

    private OpenAiChatModel buildOpenAiCompatIfConfigured(ChatModelFallbackProperties props) {
        ProviderConfig cfg = props.getProviders().get("openai-compat");
        if (cfg == null || StrUtil.isBlank(cfg.getApiKey())) {
            log.info("openai-compat provider not configured (no api-key), fallback chain degraded");
            return null;
        }
        // 手工 new OpenAiApi + OpenAiChatModel,不走 starter auto-config
        ...
    }
}
```

### 7.2 启动校验逻辑

1. 每个 chain 的每个 candidate,`provider` 必须在 `providers` map 或内置 dashscope。否则 fail-fast。
2. `openai-compat` 没填 `api-key` → 从所有 chain 末尾移除该 candidate,INFO 一行。
3. 某条 chain 移除完后变空 → 启动失败(主模型至少要有一个候选)。
4. `chains` 里没有 `primaryDefaultModel` 对应的 key → 启动失败。

### 7.3 DashScope bean 不再是 @Primary

Spring AI Alibaba 的 `DashScopeChatAutoConfiguration` 装配 `DashScopeChatModel` 时**默认不标 `@Primary`**。`FallbackChatModel` 显式 `@Primary` 后,Spring 注入 `ChatModel` 时优先选它。`FallbackChatModel` 内部用 `@Qualifier("dashScopeChatModel")` 注入 DashScope bean。

---

## 8. 与现有代码的兼容性

### 8.1 `ChatClientConfiguration` 零改动

现有 `ObjectProvider<ChatModel>` 在所有 7 个 `@Bean` 方法里取到的是 `@Primary` bean。从 DashScope ChatModel 切到 FallbackChatModel,对它们透明。

### 8.2 5 个调用方零改动

| 调用方 | catch 范围 | FallbackException 处理 |
|---|---|---|
| `LlmDraftStrategy.generate` | `catch (Exception e)` | 自动接管,走 `stubFallback.generate(input)` |
| `OodHandler.handle` | `catch (Exception e)` | 自动接管,走 `fallbackTemplate(reason)` |
| `L3LlmClassifier.classify` | `catch (Exception e)` | 自动接管,返回低置信度默认 |
| `LlmReflectionStrategy.evaluate` | `catch (Exception e)` | 自动接管,返回 passthrough(8.0) |
| `QueryRewriteNode.rewriteMulti` | `catch (Exception e)` | 自动接管,返回 `(userQuery, [userQuery])` |

`FallbackException extends RuntimeException`,现有 `catch (Exception)` 自动捕获,无需改签名。

### 8.3 与"暂停回复 / 重新生成"特性的兼容

最近一次提交(`2619809`)新增的两个特性在 graph/controller 层,跟 ChatModel 无关。FallbackChatModel 透明替换底层 ChatModel:

- **暂停**:SSE emitter close → 当前线程 `interrupted` → ChatModel.call 抛 `InterruptedException` → 走 stub fallback,符合现有行为。
- **重新生成**:用户点重生成 → 重跑 graph → 同一条降级链再走一次,可能这次主模型恢复了就用主模型。重生成可能因降级返回不同 provider 的回复,内容会差异 —— 预期行为,不算 bug。

### 8.4 与"无 ChatClient 时 stub"逻辑的关系

现在的代码模式(`ChatClientConfiguration.java:41`):
```java
ChatModel chatModel = chatModelProvider.getIfAvailable();
if (chatModel == null) {
    log.warn("No ChatModel bean, primary ChatClient not created");
    return null;
}
```

加了 FallbackChatModel 后:**只要 DashScope ChatModel 存在,FallbackChatModel 就存在,且是 @Primary**。`chatModelProvider.getIfAvailable()` 拿到的是 FallbackChatModel —— 完全兼容。

只有当**完全没有 api-key**(本地 dev 没设 `AI_DASHSCOPE_API_KEY`)时,FallbackChatModel 不创建(`@ConditionalOnBean(name = "dashScopeChatModel")`),行为同今天。

---

## 9. 测试策略

### 9.1 测试金字塔

```
Unit (90%)                      Integration (10%)
─────────────────               ─────────────────
FallbackChatModelTest           ChatModelFallbackAutoConfigurationTest
ChatModelFallbackPropertiesTest (Spring Context 启动 + bean 装配)
RetryPredicateTest
OpenAiCompatConfigTest
```

**不写**端到端真实调 DashScope/OpenAI 的测试 —— 那是手动验证脚本要做的事。

### 9.2 关键单测用例

**`FallbackChatModelTest`**(Mockito 模拟 ChatModel delegate):

| 用例 | 验证点 |
|---|---|
| `primary_success_noFallback` | 主档一次成功,只调 1 次 delegate |
| `primary_timeout_retry_success` | 主档 timeout 1 次后第 2 次成功,verify retry count=1 |
| `primary_5xx_retry_all_fail_then_secondary_success` | 主档 5xx 重试用完 → 切第二档成功 |
| `primary_4xx_no_retry_switch_immediately` | 4xx 不重试,立即切下一档 |
| `content_filter_no_retry_no_switch` | BlockException 直接抛,不重试不切档 |
| `all_candidates_exhausted_throws_FallbackException` | 异常链含各档最后一次 cause |
| `prompt_without_model_uses_default_key` | prompt.options.model=null 时取 `primaryDefaultModel` |
| `model_key_not_in_chains_warns_and_passthrough` | 未知 model 直接调 DashScope 一次 |
| `temperature_preserved_across_override` | `withModel` 不丢 temperature |
| `jitter_within_bounds` | 退避时长 ∈ [base, base+jitter] |
| `empty_response_triggers_switch` | 200 但 content 空 → 切下一档 |

**`RetryPredicateTest`**:

| 输入 | 期望 |
|---|---|
| `new ResourceAccessException(new SocketTimeoutException())` | retryable=true |
| `HttpServerErrorException.create(500, ...)` | retryable=true |
| `HttpClientErrorException.create(429, ...)` | retryable=true |
| `HttpClientErrorException.create(400, ...)` | retryable=false |
| `new IllegalStateException(new ResourceAccessException(...))` | retryable=true(深因 5 层) |
| `new RuntimeException("content filter")` | retryable=false |

**`ChatModelFallbackPropertiesTest`**(`@ConfigurationPropertiesTest`):

| 用例 | 验证点 |
|---|---|
| yml 反序列化 | chains map 正确填充 |
| `@Validated` 校验 | maxAttempts=10 时启动失败 |
| 缺 api-key 的 provider | 启动后被从 chain 中剔除 |

### 9.3 集成测试

`ChatModelFallbackAutoConfigurationTest` —— `@SpringBootTest` 启动最小化 context,验证:
- 主 bean 是 FallbackChatModel
- 缺 openai-compat api-key 时 chain 自动剔除
- @Validated 校验失败时启动失败

### 9.4 手动验证脚本

更新 `verify-multi-turn.sh`,加场景:
1. 故意把 `AI_DASHSCOPE_API_KEY` 改成无效值 → 验证服务仍能回答(降级到 OpenAI-compat)
2. 故意把 DashScope baseUrl 改成不可达 → 验证降级
3. 所有 provider api-key 都置空 → 验证 stub fallback 兜底

---

## 10. 实施步骤

```
Phase 1: 基础设施 (common module)
  ├─ 新建 chat/model/fallback/ 包
  ├─ ChatModelFallbackProperties + @Validated
  ├─ ChatModelCandidate (record)
  └─ OpenAiCompatConfig

Phase 2: 装饰器主体
  ├─ FallbackChatModel.call(Prompt)
  ├─ resolveModelKey / withModel / isRetryable
  ├─ 详细日志(WARN 含 attempt/candidate/latency)
  └─ 单测覆盖 §9.2 全部用例

Phase 3: 装配
  ├─ ChatModelFallbackAutoConfiguration
  │   ├─ 条件装配 FallbackChatModel(@Primary)
  │   ├─ 条件装配 OpenAiChatModel(手工 new)
  │   └─ chain 校验 + 缺 api-key candidate 剔除
  └─ 让 FallbackChatModel @Primary 自动覆盖 DashScope bean

Phase 4: 配置接入
  ├─ application.yml 加 agent.chat-model.fallback 默认结构
  ├─ application-local.yml / dev.yml / prod.yml 各自的 api-key 占位
  └─ README 增补配置说明

Phase 5: 测试 + 验证
  ├─ 单测全绿
  ├─ 集成测试 Spring context 启动 OK
  └─ 手动验证脚本(降级场景)

Phase 6: stub fallback 复核
  └─ 走查 5 个调用方 catch 到 FallbackException 时仍能优雅降级到 stub
     (应该已经能,因为是 catch Exception)
```

---

## 11. 风险与缓解

| 风险 | 缓解 |
|---|---|
| 不同 provider 的 system prompt 行为差异(如 OpenAI 比 qwen 更易出现"知识库"等禁词) | 降级路径只在主链失败时走,概率低;真触发时 stub fallback 兜底。**不在本设计里改 prompt** —— prompt 优化是另一条线 |
| OpenAI-compat provider 也炸了(双炸) | FallbackException 抛到调用方,stub fallback 接管。用户看到 stub 回复(现有行为),不会 500 |
| 降级时主模型的 SSE chunked 输出 vs 同步 call | 当前 LLM 调用全部同步,降级也是同步,SSE 在外层 controller 拿到完整回复后分段推送,无影响 |
| 第三方 OpenAI-compat 返回 200 但内容空 | `isEmptyContent(resp)` 判定 → 视为失败 → 切下一档 |
| DashScope starter 升级换了 ChatModel 类名 | 装配按 `ChatModel` 接口注入而不是具体类,`@Qualifier` 用 starter 提供的 bean 名,稳定 |
| Spring AI Alibaba 的 DashScope bean 名变更 | 装配时按类型 `DashScopeChatModel` 注入(类名稳定)而不是 bean 名,或两者都用 |

---

## 12. 验收标准

1. `mvn clean test` 全绿(含新增单测和集成测试)。
2. 启动应用,日志显示 `FallbackChatModel` 装配成功 + chain 解析结果(含 INFO 提示哪些 candidate 被剔除)。
3. 手动验证脚本场景 1-3 全部通过(降级链路触发 + 用户可见行为正确)。
4. 5 个调用方单测在 mock 主模型抛 timeout 时,验证先重试、再切档、最后 stub 的完整路径(可加 1-2 个集成测试用例覆盖)。
5. `verify-multi-turn.sh` 30 轮零偏差回归通过(确认降级链路引入未破坏现有行为)。

---

## 13. 后续演进路径(超出本设计范围)

- **熔断器**:QPS 上涨时,把 retry+fallback 包到 Resilience4j CircuitBreaker 里,每档 candidate 一个独立 CB。本设计的 `FallbackChatModel` 内部结构兼容此升级。
- **流式降级**:接入 LLM 流式输出时,新增 `FallbackStreamingChatModel implements StreamingChatModel`,chain 结构复用。
- **指标**:接 Prometheus 后,在 FallbackChatModel 里加 `Counter.Builder("llm_fallback_total").tag("candidate", ...)`。
- **多 region/多账号 DashScope**:把"同家不同 model"扩展为"同家不同 endpoint",需要 properties 改成 endpoint 级配置。
