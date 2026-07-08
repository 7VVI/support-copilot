# Graph 多查询并行检索实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 `QueryRewriteNode` 扩展为生成 N 条子查询,把 `ParallelRetrievalNode` 改造为对 N 条子查询并行召回 RAG + WebSearch 并两层去重 (id + SimHash),解决对比类查询召回率低的问题。

**Architecture:** 不新增节点。`QueryRewriteNode` 输出新增 `REWRITTEN_QUERIES` 状态;`ParallelRetrievalNode` 读 list 后扇出 N×(1 或 2) 个 future,共享 deadline,合并 + 两层去重 + 截断到 `merge-top-k` 后写入 state。所有行为可通过 `agent.graph.retrieval.multi-query.enabled=false` 回滚到单查询路径。

**Tech Stack:** Java 17,Spring Boot 3.5.3,Spring AI 1.1.2,Spring AI Alibaba Graph 1.1.2.0,JUnit 5,Mockito,Lombok,Hutool,Jackson。

**Spec:** `docs/superpowers/specs/2026-07-01-multi-query-retrieval-design.md`

---

## 文件清单

**新增:**
- `support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/text/SimhashUtil.java`
- `support-copilot-common/src/test/java/com/hmoob/supportcopilot/common/text/SimhashUtilTest.java`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/dto/RewriteResult.java`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphRetrievalProperties.java`

**修改:**
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/StateKeys.java` — 新增 `REWRITTEN_QUERIES`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/ChatStateAccessor.java` — 新增 `getRewrittenQueries()`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNode.java` — 重写:多查询展开
- `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNodeTest.java` — 扩展
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNode.java` — 重写:扇出 + 去重
- `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNodeTest.java` — 扩展
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java` — 装配新参数
- `support-copilot-web/src/main/resources/application.yml` — 新增配置键

---

## Task 1: SimhashUtil 工具类

64-bit SimHash 实现,无外部依赖。供 `ParallelRetrievalNode` 第二层去重使用。

**Files:**
- Create: `support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/text/SimhashUtil.java`
- Test: `support-copilot-common/src/test/java/com/hmoob/supportcopilot/common/text/SimhashUtilTest.java`

- [ ] **Step 1: 写失败的测试**

Create `support-copilot-common/src/test/java/com/hmoob/supportcopilot/common/text/SimhashUtilTest.java`:

```java
package com.hmoob.supportcopilot.common.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimhashUtilTest {

    @Test
    void simhash_identicalText_sameFingerprint() {
        String text = "中海达 SLAM RTK 是一款高精度测绘设备";
        long fp1 = SimhashUtil.simhash(text);
        long fp2 = SimhashUtil.simhash(text);
        assertEquals(fp1, fp2, "identical text must produce identical fingerprint");
    }

    @Test
    void simhash_wordReorder_smallHammingDistance() {
        // 词序打乱、个别虚词差异,SimHash 应判定为近似
        String a = "中海达 SLAM RTK 高精度测绘设备";
        String b = "高精度测绘设备 中海达 SLAM RTK";
        long fpA = SimhashUtil.simhash(a);
        long fpB = SimhashUtil.simhash(b);
        int distance = Long.bitCount(fpA ^ fpB);
        assertTrue(distance <= 3,
                "word-reordered text should have Hamming distance <= 3, got " + distance);
    }

    @Test
    void simhash_completelyDifferentText_largeHammingDistance() {
        String a = "中海达 SLAM RTK 高精度测绘设备";
        String b = "今天天气不错适合出去玩";
        long fpA = SimhashUtil.simhash(a);
        long fpB = SimhashUtil.simhash(b);
        int distance = Long.bitCount(fpA ^ fpB);
        assertTrue(distance > 10,
                "unrelated text should have large Hamming distance, got " + distance);
    }

    @Test
    void simhash_blankText_returnsZero() {
        assertEquals(0L, SimhashUtil.simhash(""));
        assertEquals(0L, SimhashUtil.simhash("   "));
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -pl support-copilot-common test -Dtest=SimhashUtilTest -q`
Expected: 编译失败,`SimhashUtil` 类不存在。

- [ ] **Step 3: 实现最小代码**

Create `support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/text/SimhashUtil.java`:

```java
package com.hmoob.supportcopilot.common.text;

import java.util.HashMap;
import java.util.Map;

/**
 * 64-bit SimHash 实现,用于文本近似去重。
 *
 * <p>分词策略:按 {@code [\s,。、;；!！?？]+} 简单切分,适配中英混合。
 * 不引入 IKAnalyzer 等分词依赖,牺牲少量精度换零依赖。</p>
 *
 * <p>哈希:JDK {@link String#hashCode()} 扩展到 64-bit。
 * 权重:词频,不区分词性。</p>
 */
public final class SimhashUtil {

    private SimhashUtil() {}

    /**
     * 计算文本的 64-bit SimHash 指纹。
     *
     * @param text 输入文本,blank 时返回 0
     * @return 64-bit 指纹
     */
    public static long simhash(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        String[] tokens = text.split("[\\s,。、;；!！?？]+");
        Map<String, Integer> freq = new HashMap<>();
        for (String t : tokens) {
            if (t.isBlank()) continue;
            freq.merge(t, 1, Integer::sum);
        }
        if (freq.isEmpty()) {
            return 0L;
        }

        int[] bits = new int[64];
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            long hash = hash64(e.getKey());
            int weight = e.getValue();
            for (int i = 0; i < 64; i++) {
                if (((hash >> i) & 1L) == 1L) {
                    bits[i] += weight;
                } else {
                    bits[i] -= weight;
                }
            }
        }

        long fingerprint = 0L;
        for (int i = 0; i < 64; i++) {
            if (bits[i] > 0) {
                fingerprint |= (1L << i);
            }
        }
        return fingerprint;
    }

    /** 64-bit hash:用 String.hashCode() 高 32 位 + 位移扩展,避免引入 Guava Hashing。 */
    private static long hash64(String s) {
        int h = s.hashCode();
        return ((long) h << 32) | (h & 0xFFFFFFFFL);
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -pl support-copilot-common test -Dtest=SimhashUtilTest -q`
Expected: 4 tests PASS。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/text/SimhashUtil.java \
        support-copilot-common/src/test/java/com/hmoob/supportcopilot/common/text/SimhashUtilTest.java
git commit -m "feat(common): add SimhashUtil for near-duplicate text detection"
```

---

## Task 2: RewriteResult record + REWRITTEN_QUERIES state key

最小化的数据结构新增,为后续 QueryRewriteNode 重写做准备。

**Files:**
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/dto/RewriteResult.java`
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/StateKeys.java`
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/ChatStateAccessor.java`

- [ ] **Step 1: 新增 RewriteResult record**

Create `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/dto/RewriteResult.java`:

```java
package com.hmoob.supportcopilot.graph.dto;

import java.util.List;

/**
 * QueryRewriteNode 的 LLM 输出契约。
 *
 * <p>{@code primary} 写入 {@code REWRITTEN_QUERY} 状态(向后兼容);
 * {@code queries} 写入 {@code REWRITTEN_QUERIES} 状态,且 {@code queries.get(0)} 必须等于 {@code primary}。</p>
 *
 * @param primary 主改写,用于单查询降级路径和日志
 * @param queries 含 primary 在内的 N 条子查询
 */
public record RewriteResult(
        String primary,
        List<String> queries
) {}
```

- [ ] **Step 2: 新增 StateKeys.REWRITTEN_QUERIES**

Modify `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/StateKeys.java`:

在 `REWRITTEN_QUERY` 行之后添加:

```java
    public static final String REWRITTEN_QUERY = "rewrittenQuery";
    public static final String REWRITTEN_QUERIES = "rewrittenQueries";
```

- [ ] **Step 3: 新增 ChatStateAccessor.getRewrittenQueries()**

Modify `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/ChatStateAccessor.java`:

在 `getRewrittenQuery()` 之后添加方法。完整 import 中需加 `java.util.Collections`:

```java
    public String getRewrittenQuery() {
        return StateValueReader.get(state, StateKeys.REWRITTEN_QUERY, "");
    }

    /**
     * 读 REWRITTEN_QUERIES (List<String>)。null/缺失/类型不匹配时返回空 list。
     *
     * <p>注意:经 SAA 1.1.x Jackson 序列化后,List<String> 类型保持不变,
     * 但仍然用 instanceof 防御性检查。</p>
     */
    @SuppressWarnings("unchecked")
    public List<String> getRewrittenQueries() {
        Object v = state.value(StateKeys.REWRITTEN_QUERIES).orElse(null);
        if (v instanceof List<?> list) {
            return (List<String>) list;
        }
        return Collections.emptyList();
    }
```

并在 import 区添加:

```java
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
```

- [ ] **Step 4: 编译确认**

Run: `mvn -pl support-copilot-graph compile -q`
Expected: BUILD SUCCESS。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/dto/RewriteResult.java \
        support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/StateKeys.java \
        support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/state/ChatStateAccessor.java
git commit -m "feat(graph): add RewriteResult dto + REWRITTEN_QUERIES state key"
```

---

## Task 3: GraphRetrievalProperties 配置类

集中绑定 `agent.graph.retrieval.*` 配置,替换散落的 `@Value`。

**Files:**
- Create: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphRetrievalProperties.java`

- [ ] **Step 1: 实现配置类**

Create `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphRetrievalProperties.java`:

```java
package com.hmoob.supportcopilot.graph.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Graph 检索相关配置,绑定 agent.graph.retrieval 前缀。
 *
 * <p>子结构:</p>
 * <ul>
 *   <li>{@link Simhash} — 第二层内容指纹去重配置</li>
 *   <li>{@link MultiQuery} — 多查询展开配置</li>
 * </ul>
 */
@Data
@ConfigurationProperties(prefix = "agent.graph.retrieval")
public class GraphRetrievalProperties {

    /** 检索线程池大小,应 >= multiQuery.count * 2 才不会饿死 */
    private int poolSize = 8;

    /** 单一总超时(ms),覆盖所有 RAG + Web future */
    private long timeoutMs = 10000;

    /** 是否启用 WebSearch 与 RAG 并行 */
    private boolean parallelEnabled = true;

    /** 去重后保留的最大 chunk 数 */
    private int mergeTopK = 10;

    private Simhash simhash = new Simhash();

    private MultiQuery multiQuery = new MultiQuery();

    @Data
    public static class Simhash {
        /** 是否启用第二层内容指纹去重 */
        private boolean enabled = true;
        /** 汉明距离阈值,<= threshold 视为重复 */
        private int threshold = 3;
    }

    @Data
    public static class MultiQuery {
        /** 是否启用多查询展开(false 时行为同单查询路径) */
        private boolean enabled = true;
        /** 子查询数量(含 primary) */
        private int count = 3;
        /** 展开 LLM 温度 */
        private double temperature = 0.2;
    }
}
```

- [ ] **Step 2: 在主启动类或 Config 类注册 @EnableConfigurationProperties**

Check: 搜索项目中是否已有 `@EnableConfigurationProperties` 注册:

Run: `grep -r "EnableConfigurationProperties" support-copilot-web/src/main/java/ support-copilot-graph/src/main/java/`

如果项目已经用 `@ConfigurationPropertiesScan` 或类似机制,跳过。否则在 `GraphConfiguration` 类上加注解:

Modify `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java` 第 57 行 `@Configuration` 上方添加:

```java
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@Configuration
@EnableConfigurationProperties(GraphRetrievalProperties.class)
public class GraphConfiguration {
```

- [ ] **Step 3: 编译确认**

Run: `mvn -pl support-copilot-graph compile -q`
Expected: BUILD SUCCESS。

- [ ] **Step 4: 提交**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphRetrievalProperties.java \
        support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java
git commit -m "feat(graph): add GraphRetrievalProperties for retrieval config"
```

---

## Task 4: 重写 QueryRewriteNode 支持多查询展开

把当前"纯文本单字符串改写"改为"JSON 结构化多查询输出",保留 `multi-query.enabled=false` 时的旧行为。

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNode.java`
- Modify: `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNodeTest.java`

- [ ] **Step 1: 重写 QueryRewriteNodeTest (覆盖新行为)**

Replace 整个 `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNodeTest.java`:

```java
package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QueryRewriteNodeTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ChatClient chatClient;
    private QueryRewriteNode node;
    private GraphRetrievalProperties.MultiQuery multiQueryConfig;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class);
        multiQueryConfig = new GraphRetrievalProperties.MultiQuery();
        multiQueryConfig.setEnabled(true);
        multiQueryConfig.setCount(3);
        multiQueryConfig.setTemperature(0.2);
        node = new QueryRewriteNode(chatClient, objectMapper, multiQueryConfig);
    }

    @Test
    void apply_normalQuery_returnsPrimaryAndQueries() {
        stubJsonReply(chatClient, "{\"primary\":\"E102 错误码 故障排查\","
                + "\"queries\":[\"E102 错误码 故障排查\",\"E102 错误\",\"E102 故障\"]}");

        OverAllState state = buildState("我想问一下 E102 是什么错误",
                buildIntent(BusinessDomainEnum.AFTERSALES, null));

        Map<String, Object> update = node.apply(state);

        assertEquals("E102 错误码 故障排查", update.get(StateKeys.REWRITTEN_QUERY));
        assertEquals(3, ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).size());
        assertEquals("E102 错误码 故障排查",
                ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).get(0));
    }

    @Test
    void apply_comparativeQuery_splitsIntoSeparateQueries() {
        // 用户原始 bug 用例:对比类查询应被拆分
        stubJsonReply(chatClient, "{\"primary\":\"中海达SLAM RTK 相比 小蝶RTK 独有功能\","
                + "\"queries\":[\"中海达SLAM RTK 相比 小蝶RTK 独有功能\","
                + "\"中海达 SLAM RTK 功能 特性\",\"小蝶 RTK 功能 特性\"]}");

        OverAllState state = buildState("中海达slam rtk有什么功能是小蝶rtk没有的",
                buildIntent(BusinessDomainEnum.PRODUCT, null));

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(3, queries.size());
        // 至少应包含针对两个产品的独立检索
        boolean hasZhd = queries.stream().anyMatch(q -> q.toString().contains("中海达") || q.toString().contains("SLAM"));
        boolean hasXiaodie = queries.stream().anyMatch(q -> q.toString().contains("小蝶"));
        assertTrue(hasZhd, "should contain a query targeting 中海达/SLAM");
        assertTrue(hasXiaodie, "should contain a query targeting 小蝶");
    }

    @Test
    void apply_chatClientNull_fallsBackToUserQuery() {
        QueryRewriteNode nullClientNode = new QueryRewriteNode(null, objectMapper, multiQueryConfig);

        OverAllState state = buildState("原始查询内容",
                buildIntent(BusinessDomainEnum.TECH, null));

        Map<String, Object> update = nullClientNode.apply(state);

        assertEquals("原始查询内容", update.get(StateKeys.REWRITTEN_QUERY));
        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(1, queries.size());
        assertEquals("原始查询内容", queries.get(0));
    }

    @Test
    void apply_llmThrows_fallsBackToUserQuery() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(chatClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("LLM timeout"));

        OverAllState state = buildState("fallback query",
                buildIntent(BusinessDomainEnum.PRODUCT, null));

        Map<String, Object> update = node.apply(state);

        assertEquals("fallback query", update.get(StateKeys.REWRITTEN_QUERY));
        assertEquals("fallback query",
                ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).get(0));
    }

    @Test
    void apply_corruptJson_fallsBackToUserQuery() {
        stubReply(chatClient, "not a json {");

        OverAllState state = buildState("raw query", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("raw query", update.get(StateKeys.REWRITTEN_QUERY));
    }

    @Test
    void apply_primaryEmptyButQueriesNonEmpty_primaryTakesFromQueries0() {
        stubJsonReply(chatClient, "{\"primary\":\"\","
                + "\"queries\":[\"first\",\"second\"]}");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("first", update.get(StateKeys.REWRITTEN_QUERY));
    }

    @Test
    void apply_primaryDiffersFromQueries0_forcesQueries0EqualsPrimary() {
        stubJsonReply(chatClient, "{\"primary\":\"primary-wins\","
                + "\"queries\":[\"different-first\",\"second\"]}");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("primary-wins", update.get(StateKeys.REWRITTEN_QUERY));
        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals("primary-wins", queries.get(0), "queries[0] must equal primary");
        assertEquals("second", queries.get(1), "remaining queries preserved");
    }

    @Test
    void apply_multiQueryDisabled_fallsBackToLegacySingleStringPath() {
        multiQueryConfig.setEnabled(false);
        node = new QueryRewriteNode(chatClient, objectMapper, multiQueryConfig);

        stubReply(chatClient, "legacy rewritten single");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("legacy rewritten single", update.get(StateKeys.REWRITTEN_QUERY));
        assertTrue(update.get(StateKeys.REWRITTEN_QUERIES) == null
                || ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).isEmpty(),
                "REWRITTEN_QUERIES should not be populated when multi-query disabled");
    }

    @Test
    void apply_blankUserQuery_fallsBackToBlank() {
        stubJsonReply(chatClient, "{\"primary\":\"x\",\"queries\":[\"x\"]}");

        OverAllState state = buildState("", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("", update.get(StateKeys.REWRITTEN_QUERY));
    }

    private void stubReply(ChatClient client, String reply) {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        ChatResponse chatResp = mock(ChatResponse.class);
        Generation gen = mock(Generation.class);
        AssistantMessage msg = new AssistantMessage(reply);

        when(client.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    private void stubJsonReply(ChatClient client, String json) {
        stubReply(client, json);
    }

    private OverAllState buildState(String userQuery, IntentMatchVO intent) {
        OverAllState state = mock(OverAllState.class);
        when(state.value("userQuery")).thenReturn(Optional.ofNullable(userQuery));
        when(state.value("intentResult")).thenReturn(Optional.ofNullable(intent));
        return state;
    }

    private IntentMatchVO buildIntent(BusinessDomainEnum domain, Boolean needsWebSearch) {
        IntentMatchVO intent = new IntentMatchVO();
        intent.setDomain(domain);
        intent.setNeedsWebSearch(needsWebSearch);
        return intent;
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -pl support-copilot-graph test -Dtest=QueryRewriteNodeTest -q`
Expected: 编译失败(`QueryRewriteNode` 构造函数签名变了)。

- [ ] **Step 3: 重写 QueryRewriteNode**

Replace 整个 `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNode.java`:

```java
package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.dto.RewriteResult;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 查询重写节点。两种模式:
 *
 * <p><b>multi-query 启用(默认):</b> LLM 输出 JSON,RewriteResult 含 primary + N 条子查询。
 * primary 写入 REWRITTEN_QUERY(向后兼容),queries 写入 REWRITTEN_QUERIES,queries[0] == primary。</p>
 *
 * <p><b>multi-query 关闭:</b> 走旧逻辑,纯文本输出单字符串,只写 REWRITTEN_QUERY。</p>
 *
 * <p>任何异常 / 空响应都降级为 (userQuery, [userQuery]),保证链路不中断。</p>
 */
@Slf4j
public class QueryRewriteNode implements NodeAction {

    private static final String SYS_MULTI_QUERY_PREFIX =
            "你是查询改写助手。任务:把用户的客服咨询改写为更适合向量检索的形式,并生成 ";
    private static final String SYS_MULTI_QUERY_SUFFIX = " 条子查询以扩大召回。\n\n" +
            "生成规则:\n" +
            "1. primary:保留原意,去除口语填充词(\"我想问一下\"、\"请问\"、\"那个\")," +
            "提取核心实体(产品名、故障现象、错误码),补全为完整的名词短语。与用户输入语言一致。\n" +
            "2. queries:生成 N 条用于检索的子查询,第 1 条即 primary,其余 N-1 条按以下策略:\n" +
            "   - 对比类查询(\"A 相比 B 有什么 X\"/\"A 比 B 多什么\"):拆分为分别针对 A 和 B 的独立检索(如\"A 的功能\"、\"B 的功能\"),让下游 LLM 比对。\n" +
            "   - 复合问题(\"A 的价格和保修期\"):拆分为每个子问题的独立检索。\n" +
            "   - 单一明确查询:补 2-3 条同义改写或更具体/更宽泛的版本,覆盖不同表述。\n" +
            "3. 子查询必须信息完整、可直接用于向量检索,不能是片段。\n" +
            "4. 不要回答用户问题,只做检索问法生成。\n" +
            "5. 与用户输入语言一致。\n" +
            "6. 子查询之间避免内容重复。\n\n" +
            "输出严格 JSON,不要任何额外文字、引号、前缀:\n" +
            "{\"primary\": \"...\", \"queries\": [\"...\", \"...\", \"...\"]}";

    private static final String SYS_LEGACY_QUERY_REWRITE =
            "你是查询重写助手。任务:把用户的客服咨询改写为更适合检索的形式。" +
            "要求:1.保留原意,不要回答用户问题;2.去除口语化填充词(\"我想问一下\"、\"请问\"、\"那个\"等);" +
            "3.提取核心关键词和实体(产品名、故障现象、错误码);" +
            "4.必要时补全为更完整的名词短语;5.与用户输入语言一致;" +
            "6.只输出改写后的查询,不要任何解释、引号、前缀。";

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final GraphRetrievalProperties.MultiQuery config;

    public QueryRewriteNode(ChatClient chatClient,
                            ObjectMapper objectMapper,
                            GraphRetrievalProperties.MultiQuery config) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.config = config;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);
        String userQuery = acc.getUserQuery();
        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) ? intent.getDomain() : null;

        if (!config.isEnabled()) {
            return applyLegacy(userQuery, domain);
        }
        return applyMultiQuery(userQuery, domain);
    }

    private Map<String, Object> applyLegacy(String userQuery, BusinessDomainEnum domain) {
        String rewritten = rewriteLegacy(userQuery, domain);
        if (StrUtil.isBlank(rewritten)) {
            rewritten = userQuery;
        }
        log.info("QueryRewriteNode - mode=legacy, userQuery={}, domain={}, rewritten={}",
                userQuery, domain, rewritten);
        return Map.of(StateKeys.REWRITTEN_QUERY, rewritten);
    }

    private Map<String, Object> applyMultiQuery(String userQuery, BusinessDomainEnum domain) {
        RewriteResult result = rewriteMulti(userQuery, domain);

        // 兜底:解析失败时 result 为 (userQuery, [userQuery])
        if (StrUtil.isBlank(result.primary())) {
            String primary = result.queries().isEmpty() ? userQuery : result.queries().get(0);
            result = new RewriteResult(primary, result.queries().isEmpty()
                    ? List.of(userQuery) : result.queries());
        }

        // 一致性:强制 queries[0] == primary
        List<String> queries = new ArrayList<>(result.queries());
        if (!queries.isEmpty()) {
            queries.set(0, result.primary());
        } else {
            queries.add(result.primary());
        }

        log.info("QueryRewriteNode - mode=multi, userQuery={}, domain={}, primary={}, queryCount={}",
                userQuery, domain, result.primary(), queries.size());

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.REWRITTEN_QUERY, result.primary());
        updates.put(StateKeys.REWRITTEN_QUERIES, queries);
        return updates;
    }

    private String rewriteLegacy(String userQuery, BusinessDomainEnum domain) {
        if (ObjectUtil.isNull(chatClient)) {
            log.warn("QueryRewriteNode - no chatClient, fallback to userQuery");
            return userQuery;
        }
        try {
            String prompt = "领域:" + (domain != null ? domain.getInfo() : "通用") + "\n"
                    + "原始查询:" + userQuery + "\n"
                    + "改写后的查询:";
            String reply = chatClient.prompt(prompt).call()
                    .chatResponse().getResult().getOutput().getText();
            return ObjectUtil.isNull(reply) ? "" : reply.trim();
        } catch (Exception e) {
            log.warn("QueryRewriteNode - LLM failed, fallback to userQuery, err={}", e.getMessage());
            return userQuery;
        }
    }

    private RewriteResult rewriteMulti(String userQuery, BusinessDomainEnum domain) {
        if (StrUtil.isBlank(userQuery)) {
            return new RewriteResult(userQuery, List.of(userQuery));
        }
        if (ObjectUtil.isNull(chatClient)) {
            log.warn("QueryRewriteNode - no chatClient, fallback to userQuery");
            return new RewriteResult(userQuery, List.of(userQuery));
        }
        try {
            String system = SYS_MULTI_QUERY_PREFIX + config.getCount() + SYS_MULTI_QUERY_SUFFIX;
            String prompt = "领域:" + (domain != null ? domain.getInfo() : "通用") + "\n"
                    + "原始查询:" + userQuery;
            String reply = chatClient.prompt(prompt).call()
                    .chatResponse().getResult().getOutput().getText();
            if (StrUtil.isBlank(reply)) {
                return new RewriteResult(userQuery, List.of(userQuery));
            }
            return parseRewriteResult(reply.trim(), userQuery);
        } catch (Exception e) {
            log.warn("QueryRewriteNode - LLM failed, fallback to userQuery, err={}", e.getMessage());
            return new RewriteResult(userQuery, List.of(userQuery));
        }
    }

    private RewriteResult parseRewriteResult(String json, String userQuery) {
        try {
            RewriteResult parsed = objectMapper.readValue(json, RewriteResult.class);
            if (StrUtil.isBlank(parsed.primary()) && CollUtil.isEmpty(parsed.queries())) {
                return new RewriteResult(userQuery, List.of(userQuery));
            }
            return parsed;
        } catch (Exception e) {
            log.warn("QueryRewriteNode - JSON parse failed, fallback, raw={}, err={}",
                    json, e.getMessage());
            return new RewriteResult(userQuery, List.of(userQuery));
        }
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -pl support-copilot-graph test -Dtest=QueryRewriteNodeTest -q`
Expected: 9 tests PASS。

- [ ] **Step 5: 提交**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNode.java \
        support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNodeTest.java
git commit -m "feat(graph): rewrite QueryRewriteNode for N-query LLM expansion"
```

---

## Task 5: 重写 ParallelRetrievalNode 支持 N 路扇出 + 两层去重

把当前 1 路 RAG + 1 路 Web 改为 N×RAG + N×Web 并发,合并后 id 精确去重 + SimHash 近似去重 + 截断到 merge-top-k。

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNode.java`
- Modify: `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNodeTest.java`

- [ ] **Step 1: 重写 ParallelRetrievalNodeTest**

Replace 整个 `support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNodeTest.java`:

```java
package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.rag.retrieval.VectorRetrievalService;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;
import com.hmoob.supportcopilot.search.WebSearchRouter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParallelRetrievalNodeTest {

    private VectorRetrievalService retrievalService;
    private WebSearchRouter webSearchRouter;
    private ExecutorService executor;

    private final GraphRetrievalProperties.Simhash defaultSimhash = simhashConfig(true, 3);

    @BeforeEach
    void setUp() {
        retrievalService = mock(VectorRetrievalService.class);
        webSearchRouter = mock(WebSearchRouter.class);
        executor = Executors.newFixedThreadPool(8);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(2, TimeUnit.SECONDS);
    }

    @Test
    void apply_threeQueries_fansOutToThreeRagAndThreeWebCalls() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "rag-content")));
        when(webSearchRouter.search(any(WebSearchRequest.class)))
                .thenReturn(webResp(newWeb("title", "url")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("original", "primary",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        verify(retrievalService, times(3)).retrieve(anyString(), any(), anyInt());
        verify(webSearchRouter, times(3)).search(any(WebSearchRequest.class));
        assertTrue(((List<?>) update.get("ragContext")).size() >= 1);
        assertTrue(((List<?>) update.get("webContext")).size() >= 1);
    }

    @Test
    void apply_dedupById_collapsesSameIdChunks() {
        DocChunk dup = newChunk("id-1", "content-1");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(dup));  // 3 个子查询都返回同一个 chunk

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(1, rag.size(), "duplicate id should collapse to 1");
    }

    @Test
    void apply_dedupBySimhash_collapsesNearDuplicateContent() {
        // 不同 id,内容为同 token 集合的不同排列(SimHash 距离 = 0)
        DocChunk c1 = newChunk("id-1", "中海达 SLAM RTK 高精度测绘设备");
        DocChunk c2 = newChunk("id-2", "高精度测绘设备 中海达 SLAM RTK");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(c1))
                .thenReturn(List.of(c2))
                .thenReturn(List.of());

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(1, rag.size(), "near-duplicate content (reordered tokens) should collapse via SimHash");
    }

    @Test
    void apply_simhashDisabled_keepsNearDuplicates() {
        DocChunk c1 = newChunk("id-1", "中海达 SLAM RTK 高精度测绘设备");
        DocChunk c2 = newChunk("id-2", "高精度测绘设备 中海达 SLAM RTK");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(c1))
                .thenReturn(List.of(c2))
                .thenReturn(List.of());

        ParallelRetrievalNode node = new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, 5, 10, 10000, true, simhashConfig(false, 3));
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(2, rag.size(), "simhash disabled keeps both");
    }

    @Test
    void apply_mergeTopK_truncatesAfterDedup() {
        // 3 子查询,每个返回 5 个 unique chunk(content 含 query 前缀,避免 SimHash 误合)
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenAnswer(inv -> {
                    String q = inv.getArgument(0);
                    return List.of(
                            newChunk("id-" + q + "-1", q + "-content-1"),
                            newChunk("id-" + q + "-2", q + "-content-2"),
                            newChunk("id-" + q + "-3", q + "-content-3"),
                            newChunk("id-" + q + "-4", q + "-content-4"),
                            newChunk("id-" + q + "-5", q + "-content-5"));
                });

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(10, rag.size(), "should truncate to mergeTopK=10");
    }

    @Test
    void apply_emptyQueriesList_fallsBackToRewrittenQuery() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "content")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildState("original", "rewritten-only",
                BusinessDomainEnum.TECH, false);

        node.apply(state);

        verify(retrievalService).retrieve("rewritten-only", BusinessDomainEnum.TECH, 5);
    }

    @Test
    void apply_bothQueriesEmpty_fallsBackToUserQuery() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "content")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildState("user-only", null, BusinessDomainEnum.TECH, false);

        node.apply(state);

        verify(retrievalService).retrieve("user-only", BusinessDomainEnum.TECH, 5);
    }

    @Test
    void apply_oneQueryThrows_othersStillWork() {
        when(retrievalService.retrieve(eqString("q1"), any(), anyInt()))
                .thenThrow(new RuntimeException("q1 failed"));
        when(retrievalService.retrieve(eqString("q2"), any(), anyInt()))
                .thenReturn(List.of(newChunk("c2", "content-2")));
        when(retrievalService.retrieve(eqString("q3"), any(), anyInt()))
                .thenReturn(List.of(newChunk("c3", "content-3")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(2, rag.size(), "failed query's results should not block others");
    }

    @Test
    void apply_parallelDisabled_skipsWebEvenWithMultipleQueries() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c", "content")));

        ParallelRetrievalNode node = newNode(false, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        verify(webSearchRouter, times(0)).search(any());
        assertTrue(((List<?>) update.get("webContext")).isEmpty());
    }

    @Test
    void apply_webDedupByUrl_collapsesSameUrl() {
        WebResult dup = newWeb("t", "https://dup.com");
        when(webSearchRouter.search(any(WebSearchRequest.class)))
                .thenReturn(webResp(dup));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        List<?> web = (List<?>) update.get("webContext");
        assertEquals(1, web.size(), "duplicate URL should collapse to 1");
    }

    @Test
    void apply_overallTimeout_partialResultsReturned() throws InterruptedException {
        when(retrievalService.retrieve(eqString("slow"), any(), anyInt()))
                .thenAnswer(inv -> {
                    Thread.sleep(500);
                    return List.of(newChunk("late", "late"));
                });
        when(retrievalService.retrieve(eqString("fast"), any(), anyInt()))
                .thenReturn(List.of(newChunk("fast", "fast")));

        ParallelRetrievalNode node = new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, 5, 10, 50, true, defaultSimhash);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("slow", "fast"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        // fast 在 50ms 内完成,slow 超时
        List<?> rag = (List<?>) update.get("ragContext");
        assertTrue(rag.size() <= 1, "slow future should not block fast result");
    }

    private ParallelRetrievalNode newNode(boolean parallelEnabled, int topK, int mergeTopK) {
        return new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, topK, mergeTopK, 10000,
                parallelEnabled, defaultSimhash);
    }

    private GraphRetrievalProperties.Simhash simhashConfig(boolean enabled, int threshold) {
        GraphRetrievalProperties.Simhash s = new GraphRetrievalProperties.Simhash();
        s.setEnabled(enabled);
        s.setThreshold(threshold);
        return s;
    }

    /** Mockito ArgumentMatcher eq for String — wrapper to keep imports clean. */
    private static String eqString(String s) {
        return org.mockito.ArgumentMatchers.eq(s);
    }

    private OverAllState buildState(String userQuery, String rewritten,
                                    BusinessDomainEnum domain, boolean needsWebSearch) {
        return buildStateWithQueries(userQuery, rewritten, null, domain, needsWebSearch);
    }

    private OverAllState buildStateWithQueries(String userQuery, String rewritten,
                                               List<String> queries,
                                               BusinessDomainEnum domain, boolean needsWebSearch) {
        OverAllState state = mock(OverAllState.class);
        when(state.value("userQuery")).thenReturn(Optional.ofNullable(userQuery));
        when(state.value("rewrittenQuery")).thenReturn(Optional.ofNullable(rewritten));
        when(state.value("rewrittenQueries")).thenReturn(Optional.ofNullable(queries));
        IntentMatchVO intent = new IntentMatchVO();
        intent.setDomain(domain);
        intent.setNeedsWebSearch(needsWebSearch);
        when(state.value("intentResult")).thenReturn(Optional.of(intent));
        return state;
    }

    private DocChunk newChunk(String id, String content) {
        DocChunk c = new DocChunk();
        c.setId(id);
        c.setContent(content);
        return c;
    }

    private WebResult newWeb(String title, String url) {
        WebResult w = new WebResult();
        w.setTitle(title);
        w.setUrl(url);
        return w;
    }

    private WebSearchResponse webResp(WebResult result) {
        WebSearchResponse resp = new WebSearchResponse();
        resp.setSuccess(true);
        resp.setResults(List.of(result));
        return resp;
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `mvn -pl support-copilot-graph test -Dtest=ParallelRetrievalNodeTest -q`
Expected: 编译失败(`ParallelRetrievalNode` 构造函数签名变了)。

- [ ] **Step 3: 重写 ParallelRetrievalNode**

Replace 整个 `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNode.java`:

```java
package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.hmoob.supportcopilot.common.text.SimhashUtil;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import com.hmoob.supportcopilot.rag.retrieval.VectorRetrievalService;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;
import com.hmoob.supportcopilot.search.WebSearchRouter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 并行检索节点:对 N 条子查询并行调用 RAG + WebSearch,合并后两层去重 + 截断。
 *
 * <p><b>扇出:</b>N 条子查询 × (1 RAG + 1 Web if parallelEnabled) = 最多 2N 个并发任务。
 * 单一总超时 (timeoutMs) 覆盖全部 future。</p>
 *
 * <p><b>降级链:</b>子查询 list 空 → [rewritten] → [userQuery]。任一 future 抛异常返回空 list。</p>
 *
 * <p><b>去重:</b>(1) DocChunk.id 精确 (2) 内容 SimHash 汉明距离 ≤ threshold;Web 按 URL 精确。</p>
 *
 * <p><b>截断:</b>去重后 RAG 结果截断到 mergeTopK,Web 不截断(数量本来就少)。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class ParallelRetrievalNode implements NodeAction {

    private final VectorRetrievalService retrievalService;
    private final WebSearchRouter webSearchRouter;
    private final ExecutorService executor;
    private final int topK;
    private final int mergeTopK;
    private final long timeoutMs;
    private final boolean parallelEnabled;
    private final GraphRetrievalProperties.Simhash simhashConfig;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        List<String> queries = resolveQueries(acc);
        if (queries.isEmpty()) {
            log.warn("ParallelRetrievalNode - all queries empty, returning empty contexts");
            return emptyContexts();
        }

        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) && ObjectUtil.isNotNull(intent.getDomain())
                ? intent.getDomain() : BusinessDomainEnum.AFTERSALES;

        List<CompletableFuture<List<DocChunk>>> ragFutures = queries.stream()
                .map(q -> supplyRag(q, domain))
                .toList();
        List<CompletableFuture<List<WebResult>>> webFutures = parallelEnabled
                ? queries.stream().map(this::supplyWeb).toList()
                : List.of();

        try {
            CompletableFuture.allOf(allOf(ragFutures, webFutures)).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("ParallelRetrievalNode - overall timeout after {}ms, queryCount={}", timeoutMs, queries.size());
        } catch (Exception e) {
            log.warn("ParallelRetrievalNode - wait failed, err={}", e.getMessage());
        }

        List<DocChunk> ragRaw = ragFutures.stream()
                .map(f -> f.getNow(List.of()))
                .flatMap(List::stream)
                .toList();
        List<WebResult> webRaw = webFutures.stream()
                .map(f -> f.getNow(List.of()))
                .flatMap(List::stream)
                .toList();

        List<DocChunk> ragFinal = dedupChunks(ragRaw).stream()
                .limit(mergeTopK)
                .toList();
        List<WebResult> webFinal = dedupWebByUrl(webRaw);

        emitRagEvent(ragFinal, domain);
        if (parallelEnabled) {
            emitWebEvent(webFinal);
        }

        log.info("ParallelRetrievalNode - queryCount={}, ragCalls={}, webCalls={}, "
                        + "ragRaw={}, webRaw={}, ragAfterDedup={}, webAfterDedup={}, parallelEnabled={}",
                queries.size(), ragFutures.size(), webFutures.size(),
                ragRaw.size(), webRaw.size(), ragFinal.size(), webFinal.size(), parallelEnabled);

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.RAG_CONTEXT, ragFinal);
        updates.put(StateKeys.WEB_CONTEXT, webFinal);
        return updates;
    }

    private List<String> resolveQueries(ChatStateAccessor acc) {
        List<String> queries = acc.getRewrittenQueries();
        if (CollUtil.isEmpty(queries)) {
            String single = acc.getRewrittenQuery();
            queries = StrUtil.isNotBlank(single) ? List.of(single) : List.of();
        }
        if (CollUtil.isEmpty(queries)) {
            String user = acc.getUserQuery();
            queries = StrUtil.isNotBlank(user) ? List.of(user) : List.of();
        }
        return queries.stream().filter(StrUtil::isNotBlank).distinct().toList();
    }

    private CompletableFuture<List<DocChunk>> supplyRag(String query, BusinessDomainEnum domain) {
        return CompletableFuture.supplyAsync(() -> {
            if (ObjectUtil.isNull(retrievalService)) {
                log.warn("ParallelRetrievalNode - retrievalService null, returning empty");
                return List.of();
            }
            try {
                return retrievalService.retrieve(query, domain, topK);
            } catch (Exception e) {
                log.warn("ParallelRetrievalNode - rag failed, query={}, err={}", query, e.getMessage());
                return List.of();
            }
        }, executor);
    }

    private CompletableFuture<List<WebResult>> supplyWeb(String query) {
        return CompletableFuture.supplyAsync(() -> {
            if (ObjectUtil.isNull(webSearchRouter)) {
                log.warn("ParallelRetrievalNode - webSearchRouter null, returning empty");
                return List.of();
            }
            try {
                WebSearchRequest req = new WebSearchRequest();
                req.setQuery(query);
                WebSearchResponse resp = webSearchRouter.search(req);
                return CollUtil.isEmpty(resp.getResults()) ? List.of() : resp.getResults();
            } catch (Exception e) {
                log.warn("ParallelRetrievalNode - web failed, query={}, err={}", query, e.getMessage());
                return List.of();
            }
        }, executor);
    }

    private CompletableFuture<Void> allOf(List<? extends CompletableFuture<?>> ragFutures,
                                          List<? extends CompletableFuture<?>> webFutures) {
        List<CompletableFuture<?>> all = new ArrayList<>();
        all.addAll(ragFutures);
        all.addAll(webFutures);
        return CompletableFuture.allOf(all.toArray(new CompletableFuture[0]));
    }

    private List<DocChunk> dedupChunks(List<DocChunk> raw) {
        List<DocChunk> afterId = dedupById(raw);
        return simhashConfig.isEnabled() ? dedupBySimhash(afterId, simhashConfig.getThreshold()) : afterId;
    }

    private List<DocChunk> dedupById(List<DocChunk> chunks) {
        Map<String, DocChunk> byId = new LinkedHashMap<>();
        for (DocChunk c : chunks) {
            if (StrUtil.isBlank(c.getId())) continue;
            byId.putIfAbsent(c.getId(), c);
        }
        return new ArrayList<>(byId.values());
    }

    private List<DocChunk> dedupBySimhash(List<DocChunk> chunks, int threshold) {
        List<DocChunk> result = new ArrayList<>();
        List<Long> fingerprints = new ArrayList<>();
        for (DocChunk c : chunks) {
            if (StrUtil.isBlank(c.getContent())) {
                result.add(c);
                continue;
            }
            long fp = SimhashUtil.simhash(c.getContent());
            boolean dup = fingerprints.stream()
                    .anyMatch(existing -> Long.bitCount(existing ^ fp) < threshold);
            if (!dup) {
                result.add(c);
                fingerprints.add(fp);
            }
        }
        return result;
    }

    private List<WebResult> dedupWebByUrl(List<WebResult> results) {
        Map<String, WebResult> byUrl = new LinkedHashMap<>();
        for (WebResult r : results) {
            if (StrUtil.isBlank(r.getUrl())) continue;
            byUrl.putIfAbsent(r.getUrl(), r);
        }
        return new ArrayList<>(byUrl.values());
    }

    private Map<String, Object> emptyContexts() {
        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.RAG_CONTEXT, List.of());
        updates.put(StateKeys.WEB_CONTEXT, List.of());
        return updates;
    }

    private void emitRagEvent(List<DocChunk> chunks, BusinessDomainEnum domain) {
        List<Map<String, String>> sources = chunks.stream()
                .map(c -> {
                    String title = ObjectUtil.isNotNull(c.getMetadata()) && ObjectUtil.isNotNull(c.getMetadata().getTitleH1())
                            ? c.getMetadata().getTitleH1() : "";
                    String content = ObjectUtil.isNotNull(c.getContent()) ? c.getContent() : "";
                    return Map.of("title", title, "content", content);
                })
                .toList();
        ChatEventBridge.emit("rag", Map.of(
                "sources", sources,
                "domain", domain.name(),
                "count", chunks.size()
        ));
    }

    private void emitWebEvent(List<WebResult> results) {
        ChatEventBridge.emit("web", Map.of(
                "count", results.size(),
                "results", results.stream()
                        .map(r -> Map.of(
                                "title", ObjectUtil.isNotNull(r.getTitle()) ? r.getTitle() : "",
                                "url", ObjectUtil.isNotNull(r.getUrl()) ? r.getUrl() : ""
                        ))
                        .toList()
        ));
    }
}
```

- [ ] **Step 4: 运行测试确认通过**

Run: `mvn -pl support-copilot-graph test -Dtest=ParallelRetrievalNodeTest -q`
Expected: 11 tests PASS。

- [ ] **Step 5: 运行整个 graph 模块测试确认无回归**

Run: `mvn -pl support-copilot-graph test -q`
Expected: 全部 PASS。如果 `QueryRewriteParallelFlowTest` / `WebSearchFlowTest` / `ChatRunnerIntegrationTest` 等集成测试失败,这是因为它们构造节点时用的是旧构造函数签名 — 在 Task 6 修复。

- [ ] **Step 6: 提交**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNode.java \
        support-copilot-graph/src/test/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNodeTest.java
git commit -m "feat(graph): rewrite ParallelRetrievalNode for N-query fan-out + 2-layer dedup"
```

---

## Task 6: 装配 GraphConfiguration

把 `GraphRetrievalProperties` 注入到 `QueryRewriteNode` / `ParallelRetrievalNode` 的构造,顺手把硬编码的 `topK=5` 绑到 `${agent.rag.retrieve-top-k}`。注册 `REWRITTEN_QUERIES` 状态 key。

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java`

- [ ] **Step 1: 改 chatCompiledGraph Bean 签名**

Modify `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java`:

在 import 区添加:

```java
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
```

把 `chatCompiledGraph` 方法签名和 bean 构造部分修改为:

```java
    @Bean
    public CompiledGraph chatCompiledGraph(
            IntentRecognitionService intentService,
            ObjectProvider<VectorRetrievalService> retrievalProvider,
            ReflectionStrategy reflectionStrategy,
            WebSearchRouter webSearchRouter,
            DraftStrategy draftStrategy,
            @Qualifier("chatClientQueryRewrite") ObjectProvider<ChatClient> rewriteClientProvider,
            ExecutorService graphRetrievalExecutor,
            GraphRetrievalProperties retrievalProps,
            ObjectMapper objectMapper,
            @Value("${agent.rag.retrieve-top-k:5}") int ragTopK) throws Exception {

        VectorRetrievalService retrieval = retrievalProvider.getIfAvailable();
        ChatClient rewriteClient = rewriteClientProvider.getIfAvailable();

        LoadHistoryNode loadHistory = new LoadHistoryNode();
        IntentRecognizeNode intent = new IntentRecognizeNode(intentService);
        QueryRewriteNode queryRewrite = new QueryRewriteNode(
                rewriteClient, objectMapper, retrievalProps.getMultiQuery());
        ParallelRetrievalNode parallelRetrieval = new ParallelRetrievalNode(
                retrieval, webSearchRouter, graphRetrievalExecutor,
                ragTopK,
                retrievalProps.getMergeTopK(),
                retrievalProps.getTimeoutMs(),
                retrievalProps.isParallelEnabled(),
                retrievalProps.getSimhash());
        GenerateDraftNode generateDraft = new GenerateDraftNode(draftStrategy);
        ReflectNode reflect = new ReflectNode(reflectionStrategy);
        FinalizeNode finalize = new FinalizeNode();
```

- [ ] **Step 2: 注册 REWRITTEN_QUERIES KeyStrategy**

Modify 同一文件 `createKeyStrategyFactory()` 方法,在 `strategies.put(StateKeys.REWRITTEN_QUERY, strategy);` 后添加:

```java
            strategies.put(StateKeys.REWRITTEN_QUERY, strategy);
            strategies.put(StateKeys.REWRITTEN_QUERIES, strategy);
```

- [ ] **Step 3: 编译并跑全部测试**

Run: `mvn -pl support-copilot-graph test -q`
Expected: 全部 PASS。集成测试可能仍然失败,因为它们用旧构造函数 — 看下一步。

- [ ] **Step 4: 修复集成测试中直接构造节点的代码**

如果 Step 3 报错,在 `QueryRewriteParallelFlowTest` 等测试中:

```bash
grep -rn "new QueryRewriteNode\|new ParallelRetrievalNode" support-copilot-graph/src/test/
```

按报错位置,把测试 fixture 改为新构造签名。例如:

```java
// 旧:
new QueryRewriteNode(chatClient)
// 新:
new QueryRewriteNode(chatClient, new ObjectMapper(), multiQueryConfig)

// 旧:
new ParallelRetrievalNode(retrieval, web, exec, 5, 10000, true)
// 新:
new ParallelRetrievalNode(retrieval, web, exec, 5, 10, 10000, true, simhashConfig)
```

如果集成测试是用 `@SpringBootTest` 自动注入 bean 的,这步不需要改动(Step 1 已经改了 Bean 装配)。

- [ ] **Step 5: 跑全部 graph 模块测试**

Run: `mvn -pl support-copilot-graph test -q`
Expected: 全部 PASS。

- [ ] **Step 6: 提交**

```bash
git add support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java \
        support-copilot-graph/src/test/
git commit -m "feat(graph): wire GraphRetrievalProperties into nodes, bind topK to config"
```

---

## Task 7: 更新 application.yml

新增 `merge-top-k`、`simhash.*`、`multi-query.*` 配置项。

**Files:**
- Modify: `support-copilot-web/src/main/resources/application.yml`

- [ ] **Step 1: 找到 agent.graph.retrieval 段**

Run: `grep -n "agent:" support-copilot-web/src/main/resources/application.yml`
找到 `agent.graph.retrieval` 段落。

- [ ] **Step 2: 扩展配置**

Modify `support-copilot-web/src/main/resources/application.yml`,把 `agent.graph.retrieval` 段替换为:

```yaml
    graph:
      retrieval:
        pool-size: 8
        timeout-ms: 10000
        parallel-enabled: true
        merge-top-k: 10
        simhash:
          enabled: true
          threshold: 3
        multi-query:
          enabled: true
          count: 3
          temperature: 0.2
```

- [ ] **Step 3: 启动应用确认无报错**

Run: `mvn -pl support-copilot-web spring-boot:run -q` (后台运行 5-10 秒后 Ctrl+C)

Expected: 启动日志中看到
```
Building domain ChatClient: queryRewrite
...
CompiledGraph assembled, retrievalAvailable=true, rewriteClientAvailable=true, parallelEnabled=true
```

无 `BindException` / `BeanCreationException`。

- [ ] **Step 4: 提交**

```bash
git add support-copilot-web/src/main/resources/application.yml
git commit -m "chore(yml): add multi-query/simhash/merge-top-k config keys"
```

---

## Task 8: 端到端手测验证

发送用户原始 bug 的查询,验证 `REWRITTEN_QUERIES` 非空且 `RAG_CONTEXT` 不为空。

**Files:** (无代码改动,纯验证)

- [ ] **Step 1: 启动应用**

```bash
mvn -pl support-copilot-web spring-boot:run
```

等启动完成。

- [ ] **Step 2: 发送对比类查询**

新开终端:

```bash
curl -X POST http://localhost:8080/api/chat \
  -H "Content-Type: application/json" \
  -d '{
    "sessionId": "test-multi-query-1",
    "query": "中海达slam rtk有什么功能是小蝶rtk没有的"
  }'
```

(端点路径以实际为准;若不是 `/api/chat`,查 `support-copilot-web/src/main/java/.../controller/` 找正确路径。)

- [ ] **Step 3: 检查应用日志**

期望在日志中看到:

```
QueryRewriteNode - mode=multi, userQuery=中海达slam rtk有什么功能是小蝶rtk没有的, domain=PRODUCT, primary=..., queryCount=3
ParallelRetrievalNode - queryCount=3, ragCalls=3, webCalls=3, ragRaw=N, webRaw=N, ragAfterDedup=M, webAfterDedup=K, parallelEnabled=true
```

`queryCount` 应为 3(或配置值)。`ragAfterDedup` 应该 ≥ 1(对比当前的"知识库中未提供...")。

- [ ] **Step 4: 检查响应**

期望响应 `reply` 不再是"知识库中未提供..."空回复。即使是 fallback 也应该比之前好,因为多查询召回覆盖更广。

如果仍然返回空回复,说明:
- LLM 没有按 prompt 拆分 → 检查 `primary` 和 `queries` 内容
- 知识库真的没有这两个产品的资料 → 不是本任务的 bug

- [ ] **Step 5: 测试 multi-query.enabled=false 回滚**

修改 `application.yml` 设 `multi-query.enabled: false`,重启应用,重发同样的查询。

期望:
- `QueryRewriteNode - mode=legacy` 出现在日志
- 行为同改造前(单字符串改写)
- 没有 `REWRITTEN_QUERIES` 状态被写入

验证完恢复 `enabled: true`。

- [ ] **Step 6: 提交手测记录(可选)**

无代码改动,跳过 commit。如果手测发现 bug,创建后续任务修复。

---

## 完成检查

- [ ] 所有 8 个 task 的 checkbox 全部勾选
- [ ] `mvn -pl support-copilot-common,support-copilot-graph test -q` 全绿
- [ ] 应用启动无 BeanCreationException
- [ ] 端到端手测通过(queryCount ≥ 2,ragAfterDedup ≥ 1)
- [ ] `multi-query.enabled=false` 回滚路径有效

## 风险点(实施时关注)

1. **Task 6 Step 4**:集成测试可能直接 `new QueryRewriteNode(chatClient)`,需要逐个修。如果太多,考虑保留一个旧的兼容构造函数(不推荐,违反 YAGNI)。
2. **Task 7 Step 3**:Spring Boot 启动可能因为缺少 MCP / DashScope key 而失败,这是环境问题,不是本任务 bug。看到 `retrievalAvailable=false` / `rewriteClientAvailable=false` 属正常。
3. **Task 8**:Zhipu 知识库是否真有"小蝶 RTK"的资料是外部因素,本任务只能保证召回问法正确,不能保证一定召回到。
