# Graph LLM Integration Implementation Plan (M5)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace `GenerateDraftNode` stub and `StubReflectionStrategy` with real LLM calls, domain-aware via 5 ChatClient beans (1 generic @Primary + 3 domain + 1 reflection).

**Architecture:** `DraftStrategy` interface in graph.draft package mirrors the existing `ReflectionStrategy` pattern. `LlmDraftStrategy` (default) routes to domain-specific ChatClient by `BusinessDomainEnum`; falls back to stub concatenation when ChatClient unavailable. `LlmReflectionStrategy` (default) returns JSON score; falls back to fixed 8.0 passthrough. `ChatClientConfiguration` expanded from 1 to 5 beans, all `ObjectProvider<ChatModel>` null-safe.

**Tech Stack:** Spring AI 1.1.2 (`ChatClient`, `ChatModel`), SAA 1.1.2.0 DashScope, Jackson JSON, JUnit 5 + Mockito (already on test classpath via spring-boot-starter-test).

**Spec:** `docs/superpowers/specs/2026-06-29-graph-llm-integration-design.md`

---

## File Structure

**New files (graph module):**
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftStrategy.java` — interface
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftInput.java` — DTO
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategy.java` — default impl
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategy.java` — explicit opt-in
- `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategyTest.java`
- `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategyTest.java`

**New files (reflection module):**
- `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategy.java` — default impl
- `support-copilot-reflection/src/test/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategyTest.java`

**Modified files:**
- `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/ChatClientConfiguration.java` — 1→5 beans
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/GenerateDraftNode.java` — delegate to strategy
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java` — inject DraftStrategy
- `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/StubReflectionStrategy.java` — drop matchIfMissing
- `support-copilot-web/src/main/resources/application.yml` — add draft/reflection strategy config

---

## Task 1: DraftStrategy interface + DraftInput DTO

**Files:**
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftStrategy.java`
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftInput.java`

- [ ] **Step 1: Create DraftStrategy interface**

```java
package com.hmoob.supportcopilot.graph.draft;

public interface DraftStrategy {

    String generate(DraftInput input);

    String strategyName();
}
```

- [ ] **Step 2: Create DraftInput DTO**

```java
package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.Data;

import java.util.List;

@Data
public class DraftInput {
    private String userQuery;
    private List<DocChunk> ragContext;
    private BusinessDomainEnum domain;
    /** 重试时非空 */
    private String previousDraft;
    /** 重试时非空 */
    private String reflectionFeedback;
}
```

- [ ] **Step 3: Verify compile**

Run: `mvn -pl support-copilot-graph -am compile -q`
Expected: no output (success)

- [ ] **Step 4: Commit**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/
git commit -m "feat(graph): add DraftStrategy interface and DraftInput DTO"
```

---

## Task 2: StubDraftStrategy (move existing stub logic)

**Files:**
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategy.java`
- Test: `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategyTest.java`

- [ ] **Step 1: Write the failing test**

```java
package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubDraftStrategyTest {

    private final StubDraftStrategy strategy = new StubDraftStrategy();

    @Test
    void generate_emptyRagContext_returnsNotFoundMessage() {
        DraftInput input = new DraftInput();
        input.setUserQuery("E102 错误");
        input.setRagContext(List.of());
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = strategy.generate(input);

        assertTrue(draft.contains("关于「E102 错误」"));
        assertTrue(draft.contains("没有找到相关资料"));
    }

    @Test
    void generate_withChunks_concatenatesFirstThree() {
        DocChunk c1 = newChunk("文档A", "内容A");
        DocChunk c2 = newChunk("文档B", "内容B");
        DraftInput input = new DraftInput();
        input.setUserQuery("怎么退货");
        input.setRagContext(List.of(c1, c2));
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = strategy.generate(input);

        assertTrue(draft.contains("根据知识库,关于「怎么退货」"));
        assertTrue(draft.contains("[文档A] 内容A"));
        assertTrue(draft.contains("[文档B] 内容B"));
    }

    @Test
    void generate_withFeedback_prependsRetryMarker() {
        DraftInput input = new DraftInput();
        input.setUserQuery("q");
        input.setRagContext(List.of());
        input.setReflectionFeedback("补充步骤");

        String draft = strategy.generate(input);

        assertTrue(draft.startsWith("[根据评审反馈改进]"));
        assertTrue(draft.contains("[已根据反馈调整:补充步骤]"));
    }

    @Test
    void strategyName_isStub() {
        assertEquals("stub", strategy.strategyName());
    }

    private DocChunk newChunk(String title, String content) {
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1(title);
        c.setMetadata(m);
        c.setContent(content);
        return c;
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -pl support-copilot-graph test -Dtest=StubDraftStrategyTest`
Expected: FAIL (compilation error — `StubDraftStrategy` does not exist)

- [ ] **Step 3: Implement StubDraftStrategy** (搬现有 GenerateDraftNode 的拼字符串逻辑)

```java
package com.hmoob.supportcopilot.graph.draft;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Draft 生成 stub 策略:把 RAG chunks 字符串拼接,不调 LLM。
 * 显式 opt-in(agent.draft.strategy=stub),用于测试/省钱场景。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.draft", name = "strategy", havingValue = "stub")
public class StubDraftStrategy implements DraftStrategy {

    @Override
    public String generate(DraftInput input) {
        String query = input.getUserQuery();
        List<DocChunk> chunks = input.getRagContext() == null ? List.of() : input.getRagContext();
        String feedback = input.getReflectionFeedback();

        StringBuilder draft = new StringBuilder();
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("[根据评审反馈改进] ");
        }
        if (CollUtil.isEmpty(chunks)) {
            draft.append("关于「").append(query).append("」,我目前没有找到相关资料。");
            draft.append("(stub 回答,真实 LLM 未启用)");
        } else {
            draft.append("根据知识库,关于「").append(query).append("」:\n\n");
            String references = chunks.stream()
                    .limit(3)
                    .map(c -> {
                        String title = c.getMetadata() != null ? c.getMetadata().getTitleH1() : "";
                        return "- [" + (title == null ? "" : title) + "] " + c.getContent();
                    })
                    .collect(Collectors.joining("\n"));
            draft.append(references);
        }
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("\n\n[已根据反馈调整:").append(feedback).append("]");
        }

        log.info("StubDraftStrategy - query={}, chunks={}, feedback_present={}",
                query, chunks.size(), StrUtil.isNotBlank(feedback));
        return draft.toString();
    }

    @Override
    public String strategyName() {
        return "stub";
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -pl support-copilot-graph test -Dtest=StubDraftStrategyTest`
Expected: PASS, `Tests run: 4, Failures: 0`

- [ ] **Step 5: Commit**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategy.java \
        support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategyTest.java
git commit -m "feat(graph): add StubDraftStrategy with concatenated chunk output"
```

---

## Task 3: Expand ChatClientConfiguration to 5 beans

**Files:**
- Modify: `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/ChatClientConfiguration.java`

- [ ] **Step 1: Rewrite ChatClientConfiguration with 5 beans**

```java
package com.hmoob.supportcopilot.web.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 5 个 ChatClient Bean,共用同一个 ChatModel(由 DashScopeChatAutoConfiguration 装配)。
 *
 * <p>每个 Bean 用 {@link ObjectProvider<ChatModel>} 兜底:没 api-key 时返回 null,
 * 下游(ObjectProvider<ChatClient>)拿到 null,各自走 stub 路径,不阻塞启动。</p>
 *
 * <p>{@code @Primary} 加在通用 chatClient 上,L3/OOD 的无 qualifier 注入拿到默认那个。
 * 4 个 domain/reflection Bean 用 {@code @Qualifier} 区分。</p>
 */
@Slf4j
@Configuration
@ConditionalOnClass({ChatClient.class, ChatModel.class})
public class ChatClientConfiguration {

    private static final String SYS_AFTERSALES =
            "你是 support-copilot 售后客服助手。专注故障排查、使用咨询、退货咨询。" +
            "基于知识库作答,步骤清晰、语气耐心。资料不足坦诚说明并建议联系人工客服,不编造。中文回复。";

    private static final String SYS_TECH =
            "你是 support-copilot 技术顾问。专注架构咨询、技术文档、API 集成。" +
            "基于文档作答,术语准确,必要时给代码示例。资料不足坦诚说明,不编造。中文回复。";

    private static final String SYS_PRODUCT =
            "你是 support-copilot 产品顾问。专注规格、价格、产品对比。" +
            "基于资料作答,数据准确,不猜测价格(无资料建议咨询销售)。资料不足坦诚说明。中文回复。";

    private static final String SYS_REFLECTION =
            "你是客服回答质量评审员。从准确性、完整性、相关性、语气 4 维度评估。" +
            "客观严格,不被文笔误导。输出严格 JSON。";

    @Bean
    @Primary
    public ChatClient chatClient(ObjectProvider<ChatModel> chatModelProvider) {
        ChatModel chatModel = chatModelProvider.getIfAvailable();
        if (chatModel == null) {
            log.warn("No ChatModel bean, primary ChatClient not created");
            return null;
        }
        return ChatClient.builder(chatModel).build();
    }

    @Bean("chatClientAftersales")
    public ChatClient chatClientAftersales(ObjectProvider<ChatModel> chatModelProvider) {
        return buildDomainClient(chatModelProvider, SYS_AFTERSALES, "aftersales");
    }

    @Bean("chatClientTech")
    public ChatClient chatClientTech(ObjectProvider<ChatModel> chatModelProvider) {
        return buildDomainClient(chatModelProvider, SYS_TECH, "tech");
    }

    @Bean("chatClientProduct")
    public ChatClient chatClientProduct(ObjectProvider<ChatModel> chatModelProvider) {
        return buildDomainClient(chatModelProvider, SYS_PRODUCT, "product");
    }

    @Bean("chatClientReflection")
    public ChatClient chatClientReflection(ObjectProvider<ChatModel> chatModelProvider) {
        return buildDomainClient(chatModelProvider, SYS_REFLECTION, "reflection");
    }

    private ChatClient buildDomainClient(ObjectProvider<ChatModel> provider, String systemPrompt, String label) {
        ChatModel chatModel = provider.getIfAvailable();
        if (chatModel == null) {
            return null;
        }
        log.info("Building domain ChatClient: {}", label);
        return ChatClient.builder(chatModel).defaultSystem(systemPrompt).build();
    }
}
```

- [ ] **Step 2: Verify compile + existing tests still pass**

Run: `mvn -pl support-copilot-web -am test`
Expected: BUILD SUCCESS, all existing tests pass (ChatSseStreamTest, HealthControllerTest)

- [ ] **Step 3: Commit**

```bash
git add support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/ChatClientConfiguration.java
git commit -m "feat(web): expand to 5 ChatClient beans (1 primary + 3 domain + reflection)"
```

---

## Task 4: LlmDraftStrategy

**Files:**
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategy.java`
- Test: `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategyTest.java`

- [ ] **Step 1: Write the failing test**

```java
package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmDraftStrategyTest {

    private ChatClient aftersalesClient;
    private ChatClient techClient;
    private ChatClient productClient;
    private LlmDraftStrategy strategy;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        aftersalesClient = mock(ChatClient.class);
        techClient = mock(ChatClient.class);
        productClient = mock(ChatClient.class);
        ObjectProvider<ChatClient> aftersales = mockProvider(aftersalesClient);
        ObjectProvider<ChatClient> tech = mockProvider(techClient);
        ObjectProvider<ChatClient> product = mockProvider(productClient);
        strategy = new LlmDraftStrategy(aftersales, tech, product);
    }

    @Test
    void generate_nullClients_fallsBackToStubConcatenation() {
        // 用 null ObjectProvider 重构 strategy
        ObjectProvider<ChatClient> empty = Mockito.mock(ObjectProvider.class);
        when(empty.getIfAvailable()).thenReturn(null);
        LlmDraftStrategy noLlm = new LlmDraftStrategy(empty, empty, empty);

        DraftInput input = new DraftInput();
        input.setUserQuery("E102");
        input.setRagContext(List.of());
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = noLlm.generate(input);
        assertTrue(draft.contains("关于「E102」"));
        assertTrue(draft.contains("没有找到相关资料"));
    }

    @Test
    void generate_withAftersalesClient_routesToAftersalesAndReturnsLlmText() {
        stubChatClientReply(aftersalesClient, "售后回复内容");

        DraftInput input = buildInput(BusinessDomainEnum.AFTERSALES);
        assertEquals("售后回复内容", strategy.generate(input));
    }

    @Test
    void generate_withTechClient_routesToTech() {
        stubChatClientReply(techClient, "技术回复");
        assertEquals("技术回复", strategy.generate(buildInput(BusinessDomainEnum.TECH)));
    }

    @Test
    void generate_withProductClient_routesToProduct() {
        stubChatClientReply(productClient, "产品回复");
        assertEquals("产品回复", strategy.generate(buildInput(BusinessDomainEnum.PRODUCT)));
    }

    @Test
    void generate_llmThrows_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(aftersalesClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("LLM timeout"));

        DraftInput input = buildInput(BusinessDomainEnum.AFTERSALES);
        String draft = strategy.generate(input);
        assertTrue(draft.contains("关于「query」"));  // stub 兜底
    }

    @Test
    void strategyName_isLlm() {
        assertEquals("llm", strategy.strategyName());
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<ChatClient> mockProvider(ChatClient client) {
        ObjectProvider<ChatClient> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(client);
        return p;
    }

    private void stubChatClientReply(ChatClient client, String reply) {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        org.springframework.ai.chat.model.ChatResponse chatResp = mock(org.springframework.ai.chat.model.ChatResponse.class);
        org.springframework.ai.chat.model.Generation gen = mock(org.springframework.ai.chat.model.Generation.class);
        org.springframework.ai.chat.messages.AssistantMessage msg = new org.springframework.ai.chat.messages.AssistantMessage(reply);

        when(client.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    private DraftInput buildInput(BusinessDomainEnum domain) {
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1("ref1");
        c.setMetadata(m);
        c.setContent("content1");

        DraftInput input = new DraftInput();
        input.setUserQuery("query");
        input.setRagContext(List.of(c));
        input.setDomain(domain);
        return input;
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -pl support-copilot-graph test -Dtest=LlmDraftStrategyTest`
Expected: FAIL (compilation error — `LlmDraftStrategy` does not exist)

- [ ] **Step 3: Implement LlmDraftStrategy**

```java
package com.hmoob.supportcopilot.graph.draft;

import cn.hutool.core.collection.CollUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * LLM draft 生成策略(默认)。按 {@link BusinessDomainEnum} 路由到对应 domain ChatClient,
 * system prompt 已固化角色(售后/技术/产品)。
 *
 * <p>无 ChatClient(没配 api-key)或 LLM 异常时,内部回退到 stub 拼接逻辑,保证可用。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.draft", name = "strategy",
        havingValue = "llm", matchIfMissing = true)
public class LlmDraftStrategy implements DraftStrategy {

    private final ObjectProvider<ChatClient> aftersalesProvider;
    private final ObjectProvider<ChatClient> techProvider;
    private final ObjectProvider<ChatClient> productProvider;
    private final StubDraftStrategy stubFallback = new StubDraftStrategy();

    public LlmDraftStrategy(
            @Qualifier("chatClientAftersales") ObjectProvider<ChatClient> aftersalesProvider,
            @Qualifier("chatClientTech") ObjectProvider<ChatClient> techProvider,
            @Qualifier("chatClientProduct") ObjectProvider<ChatClient> productProvider) {
        this.aftersalesProvider = aftersalesProvider;
        this.techProvider = techProvider;
        this.productProvider = productProvider;
    }

    @Override
    public String generate(DraftInput input) {
        ChatClient client = selectClient(input.getDomain());
        if (client == null) {
            log.info("LlmDraftStrategy no ChatClient for domain={}, stub fallback", input.getDomain());
            return stubFallback.generate(input);
        }
        try {
            String userPrompt = buildUserPrompt(input);
            String reply = client.prompt(userPrompt).call()
                    .chatResponse().getResult().getOutput().getText();
            log.info("LlmDraftStrategy LLM ok, domain={}, reply_len={}",
                    input.getDomain(), reply == null ? 0 : reply.length());
            return reply == null ? stubFallback.generate(input) : reply.trim();
        } catch (Exception e) {
            log.warn("LlmDraftStrategy LLM failed, stub fallback, err={}", e.getMessage());
            return stubFallback.generate(input);
        }
    }

    private ChatClient selectClient(BusinessDomainEnum domain) {
        ObjectProvider<ChatClient> provider;
        if (domain == BusinessDomainEnum.TECH) {
            provider = techProvider;
        } else if (domain == BusinessDomainEnum.PRODUCT) {
            provider = productProvider;
        } else {
            provider = aftersalesProvider;  // null 也兜底到 aftersales
        }
        return provider.getIfAvailable();
    }

    private String buildUserPrompt(DraftInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户问题:").append(input.getUserQuery()).append("\n\n");

        List<DocChunk> chunks = CollUtil.isEmpty(input.getRagContext())
                ? List.of() : input.getRagContext();
        sb.append("知识库参考:\n");
        if (chunks.isEmpty()) {
            sb.append("(无)\n");
        } else {
            String refs = IntStream.range(0, chunks.size())
                    .mapToObj(i -> {
                        DocChunk c = chunks.get(i);
                        String title = c.getMetadata() != null && c.getMetadata().getTitleH1() != null
                                ? c.getMetadata().getTitleH1() : "";
                        return "[" + (i + 1) + "] " + title + ":" + c.getContent();
                    })
                    .collect(Collectors.joining("\n"));
            sb.append(refs).append("\n");
        }

        boolean retry = input.getPreviousDraft() != null && !input.getPreviousDraft().isBlank();
        if (retry) {
            sb.append("\n上一版草稿:\n").append(input.getPreviousDraft()).append("\n\n");
            sb.append("评审反馈:\n").append(input.getReflectionFeedback()).append("\n\n");
            sb.append("请根据反馈改进回答。");
        } else {
            sb.append("\n请基于上述资料回答。直接给答案,不要重复问题,不要\"根据知识库\"之类的前言。");
            sb.append("资料不足时坦诚说明并建议联系人工客服。");
        }
        return sb.toString();
    }

    @Override
    public String strategyName() {
        return "llm";
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn -pl support-copilot-graph test -Dtest=LlmDraftStrategyTest`
Expected: PASS, `Tests run: 6, Failures: 0`

- [ ] **Step 5: Commit**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategy.java \
        support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategyTest.java
git commit -m "feat(graph): add LlmDraftStrategy with domain routing and stub fallback"
```

---

## Task 5: LlmReflectionStrategy + flip StubReflectionStrategy

**Files:**
- Create: `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategy.java`
- Test: `support-copilot-reflection/src/test/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategyTest.java`
- Modify: `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/StubReflectionStrategy.java`

- [ ] **Step 1: Write the failing test**

```java
package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmReflectionStrategyTest {

    private ChatClient reflectionClient;
    private ObjectProvider<ChatClient> provider;
    private LlmReflectionStrategy strategy;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        reflectionClient = mock(ChatClient.class);
        provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(reflectionClient);
        strategy = new LlmReflectionStrategy(provider);
    }

    @Test
    void evaluate_parsesJsonScoreAndNeedsRewrite() {
        stubReply(reflectionClient, "{\"totalScore\":6.5,\"needsRewrite\":true,\"feedback\":\"补充步骤\"}");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(6.5, r.getTotalScore());
        assertTrue(r.getNeedsRewrite());
        assertEquals("补充步骤", r.getFeedback());
    }

    @Test
    void evaluate_passesThroughWhenScoreHigh() {
        stubReply(reflectionClient, "{\"totalScore\":9.0,\"needsRewrite\":false,\"feedback\":\"准确完整\"}");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(9.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_nullClient_fallsBackToStubPassthrough() {
        ObjectProvider<ChatClient> empty = mock(ObjectProvider.class);
        when(empty.getIfAvailable()).thenReturn(null);
        LlmReflectionStrategy noLlm = new LlmReflectionStrategy(empty);

        ReflectionResult r = noLlm.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_llmThrows_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(reflectionClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("LLM error"));

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_invalidJson_fallsBackToStub() {
        stubReply(reflectionClient, "not json at all");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void strategyName_isLlm() {
        assertEquals("llm", strategy.strategyName());
    }

    private void stubReply(ChatClient client, String text) {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        ChatResponse chatResp = mock(ChatResponse.class);
        Generation gen = mock(Generation.class);
        AssistantMessage msg = new AssistantMessage(text);

        when(client.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    private ReflectionInput buildInput() {
        ReflectionInput input = new ReflectionInput();
        input.setUserQuery("怎么退货");
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1("退货政策");
        c.setMetadata(m);
        c.setContent("7天无理由退货");
        input.setRagContext(List.of(c));
        input.setDraftAnswer("您可以 7 天内联系客服退货。");
        return input;
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn -pl support-copilot-reflection test -Dtest=LlmReflectionStrategyTest`
Expected: FAIL (compilation error — `LlmReflectionStrategy` does not exist)

- [ ] **Step 3: Implement LlmReflectionStrategy**

```java
package com.hmoob.supportcopilot.reflection;

import cn.hutool.core.collection.CollUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LLM reflection 策略(默认)。调 {@code chatClientReflection} 让 LLM 评审草稿,
 * 输出严格 JSON {totalScore, needsRewrite, feedback}。
 *
 * <p>无 ChatClient 或 LLM/解析异常时,返回固定 8.0 通过(passthrough),不阻塞级联。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy",
        havingValue = "llm", matchIfMissing = true)
public class LlmReflectionStrategy implements ReflectionStrategy {

    private static final double STUB_SCORE = 8.0;
    private final ObjectProvider<ChatClient> reflectionClientProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LlmReflectionStrategy(
            @Qualifier("chatClientReflection") ObjectProvider<ChatClient> reflectionClientProvider) {
        this.reflectionClientProvider = reflectionClientProvider;
    }

    @Override
    public ReflectionResult evaluate(ReflectionInput input) {
        ChatClient client = reflectionClientProvider.getIfAvailable();
        if (client == null) {
            return stubPassthrough("no ChatClient");
        }
        try {
            String prompt = buildPrompt(input);
            String content = client.prompt(prompt).call()
                    .chatResponse().getResult().getOutput().getText();
            return parseJson(content);
        } catch (Exception e) {
            log.warn("LlmReflectionStrategy failed, passthrough: {}", e.getMessage());
            return stubPassthrough(e.getMessage());
        }
    }

    private String buildPrompt(ReflectionInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户问题:").append(input.getUserQuery()).append("\n\n");

        List<DocChunk> chunks = CollUtil.isEmpty(input.getRagContext())
                ? List.of() : input.getRagContext();
        sb.append("知识库参考:\n");
        if (chunks.isEmpty()) {
            sb.append("(无)\n");
        } else {
            for (int i = 0; i < chunks.size(); i++) {
                DocChunk c = chunks.get(i);
                String title = c.getMetadata() != null && c.getMetadata().getTitleH1() != null
                        ? c.getMetadata().getTitleH1() : "";
                sb.append("[").append(i + 1).append("] ").append(title).append(":")
                        .append(c.getContent()).append("\n");
            }
        }
        sb.append("\n待评审草稿:\n").append(input.getDraftAnswer()).append("\n\n");
        sb.append("请评审。输出严格 JSON:\n");
        sb.append("{\"totalScore\": 0.0~10.0, \"needsRewrite\": true|false, \"feedback\": \"...\"}\n");
        sb.append("只输出 JSON。needsRewrite=true 时 feedback 必须给明确改稿方向。");
        return sb.toString();
    }

    private ReflectionResult parseJson(String content) throws Exception {
        JsonNode node = objectMapper.readTree(content);
        ReflectionResult r = new ReflectionResult();
        r.setTotalScore(node.path("totalScore").asDouble(STUB_SCORE));
        r.setNeedsRewrite(node.path("needsRewrite").asBoolean(false));
        r.setFeedback(node.path("feedback").asText(""));
        log.info("LlmReflectionStrategy score={}, needsRewrite={}",
                r.getTotalScore(), r.getNeedsRewrite());
        return r;
    }

    private ReflectionResult stubPassthrough(String reason) {
        log.info("LlmReflectionStrategy passthrough, reason={}", reason);
        ReflectionResult r = new ReflectionResult();
        r.setTotalScore(STUB_SCORE);
        r.setNeedsRewrite(false);
        r.setFeedback("(reflection passthrough: " + reason + ")");
        return r;
    }

    @Override
    public String strategyName() {
        return "llm";
    }
}
```

- [ ] **Step 4: Flip StubReflectionStrategy to explicit opt-in**

Modify `StubReflectionStrategy.java` line 10 — remove `matchIfMissing = true`:

Before:
```java
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy", havingValue = "stub", matchIfMissing = true)
```

After:
```java
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy", havingValue = "stub")
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -pl support-copilot-reflection test`
Expected: PASS for both `LlmReflectionStrategyTest` (6 tests) and existing `StubReflectionStrategyTest` (2 tests)

- [ ] **Step 6: Commit**

```bash
git add support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategy.java \
        support-copilot-reflection/src/test/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategyTest.java \
        support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/StubReflectionStrategy.java
git commit -m "feat(reflection): add LlmReflectionStrategy as default, flip Stub to opt-in"
```

---

## Task 6: Refactor GenerateDraftNode + wire GraphConfiguration

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/GenerateDraftNode.java`
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java`

- [ ] **Step 1: Rewrite GenerateDraftNode to delegate to DraftStrategy**

```java
package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.util.ObjectUtil;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.draft.DraftInput;
import com.hmoob.supportcopilot.graph.draft.DraftStrategy;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.state.StateValueReader;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class GenerateDraftNode implements NodeAction {

    private final DraftStrategy draftStrategy;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) && intent.getDomain() != null
                ? intent.getDomain() : BusinessDomainEnum.AFTERSALES;

        DraftInput input = new DraftInput();
        input.setUserQuery(acc.getUserQuery());
        input.setRagContext(acc.getRagContext());
        input.setDomain(domain);
        input.setPreviousDraft(StateValueReader.get(state, StateKeys.DRAFT_ANSWER, ""));
        input.setReflectionFeedback(StateValueReader.get(state, StateKeys.REFLECTION_FEEDBACK, ""));

        Integer currentRetry = StateValueReader.get(state, StateKeys.RETRY_COUNT, 0);

        String draft = draftStrategy.generate(input);
        log.info("GenerateDraftNode - strategy={}, domain={}, feedback_present={}, retry={}",
                draftStrategy.strategyName(), domain,
                ObjectUtil.isNotNull(input.getReflectionFeedback())
                        && !input.getReflectionFeedback().isBlank(),
                currentRetry);

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.DRAFT_ANSWER, draft);
        updates.put(StateKeys.RETRY_COUNT, currentRetry + 1);
        ChatEventBridge.emit("draft", Map.of(
                "content", draft,
                "complete", true,
                "retryCount", currentRetry
        ));
        return updates;
    }
}
```

- [ ] **Step 2: Update GraphConfiguration to inject DraftStrategy and pass to GenerateDraftNode**

Find the `chatCompiledGraph` @Bean method. Add `DraftStrategy draftStrategy` to the parameter list (anywhere among the existing params). Then update the construction line.

Locate (around line 121):
```java
GenerateDraftNode generateDraft = new GenerateDraftNode();
```

Replace with:
```java
GenerateDraftNode generateDraft = new GenerateDraftNode(draftStrategy);
```

And add `DraftStrategy draftStrategy,` to the @Bean method signature (after `WebSearchRouter webSearchRouter`).

Add the import:
```java
import com.hmoob.supportcopilot.graph.draft.DraftStrategy;
```

- [ ] **Step 3: Verify compile + existing graph tests pass (stub fallback path)**

Run: `mvn -pl support-copilot-graph -am test`
Expected: BUILD SUCCESS. Existing tests (`ChatRunnerIntegrationTest`, `ReflectionFlowTest`, `WebSearchFlowTest`) pass — in the test context (no api-key), `LlmDraftStrategy` resolves null ChatClients → stub fallback → same output as before.

If `ReflectionFlowTest` fails: it likely relied on `StubReflectionStrategy` being the default. Check the test's Spring context — if it explicitly constructs or expects stub, no change needed (test uses `@SpringBootTest` with `GraphTestApplication`, which component-scans reflection package; with the flip, `LlmReflectionStrategy` becomes default but its null-ChatClient fallback returns the same 8.0/needsRewrite=false as the stub, so assertions on `finalLayer` still hold).

- [ ] **Step 4: Commit**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/GenerateDraftNode.java \
        support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java
git commit -m "refactor(graph): GenerateDraftNode delegates to DraftStrategy"
```

---

## Task 7: Config + final verification

**Files:**
- Modify: `support-copilot-web/src/main/resources/application.yml`

- [ ] **Step 1: Add draft + reflection strategy config**

In `application.yml`, under the existing `agent:` block, add `draft:` and update `reflection:`. The `agent:` block currently looks like:

```yaml
agent:
  intent:
    catalog-path: classpath:intent-catalog.yaml
    layer:
      l1: {enabled: true}
      l2: {enabled: true}
      l3: {enabled: true}
  rag:
    chunk-size: 512
    ...
  reflection:
    enabled: true
    pass-score: 7.0
    max-retry: 2
    enabled-domains:
      - PRODUCT
      - TECH
```

Insert `draft:` block after `intent:` (before `rag:`), and add `strategy: llm` to `reflection:`:

```yaml
agent:
  intent:
    catalog-path: classpath:intent-catalog.yaml
    layer:
      l1: {enabled: true}
      l2: {enabled: true}
      l3: {enabled: true}
  draft:
    strategy: llm        # llm (default) | stub
  rag:
    chunk-size: 512
    ...
  reflection:
    strategy: llm        # llm (default) | stub
    enabled: true
    pass-score: 7.0
    max-retry: 2
    enabled-domains:
      - PRODUCT
      - TECH
```

- [ ] **Step 2: Full clean test**

Run: `mvn clean test`
Expected: BUILD SUCCESS, all modules green. Total ~50+ tests, 0 failures.

- [ ] **Step 3: Manual smoke test (optional, requires DashScope api-key)**

Start the app with `dev` profile, send a query that reaches draft:

```bash
curl -X POST http://localhost:8080/api/chat -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"产品A错误码 E102 是什么意思"}'
```

Expected: `reply` field contains a natural-language LLM-generated answer (not the stub "根据知识库,关于..." concatenation). Logs show `LlmDraftStrategy LLM ok, domain=AFTERSALES, reply_len=...`.

- [ ] **Step 4: Commit**

```bash
git add support-copilot-web/src/main/resources/application.yml
git commit -m "feat(config): enable llm strategy for draft and reflection"
```

---

## Self-Review Checklist (for the implementer to re-verify)

- [ ] All 5 ChatClient beans created in `ChatClientConfiguration` with distinct names + `@Primary` on generic
- [ ] `LlmDraftStrategy` routes AFTERSALES/TECH/PRODUCT to correct qualified provider, defaults to aftersales when domain null
- [ ] `LlmDraftStrategy` returns stub concatenation when all 3 providers null OR when LLM throws
- [ ] `LlmReflectionStrategy` parses JSON `{totalScore, needsRewrite, feedback}` correctly, falls back to 8.0 passthrough on any error
- [ ] `StubReflectionStrategy` no longer has `matchIfMissing = true`
- [ ] `GenerateDraftNode` no longer contains prompt/chunk-concatenation logic (moved to strategies)
- [ ] `GraphConfiguration` injects `DraftStrategy` and passes to `GenerateDraftNode` constructor
- [ ] `application.yml` has `agent.draft.strategy: llm` and `agent.reflection.strategy: llm`
- [ ] Full `mvn clean test` passes
