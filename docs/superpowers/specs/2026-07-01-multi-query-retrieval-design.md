# Graph 多查询并行检索设计

**日期：** 2026-07-01
**模块：** `support-copilot-graph`
**前置设计：** `2026-06-30-graph-query-rewrite-parallel-design.md`

---

## 1. 背景与动机

当前 `ParallelRetrievalNode` 名为"并行"实为"RAG + WebSearch 两条并发"，每条只用**单一**改写查询。对比如下场景就暴露问题：

```
query: 中海达slam rtk有什么功能是小蝶rtk没有的
当前 rewritten: 中海达SLAM RTK相比小蝶RTK独有的功能
检索结果: 知识库未命中 → 回复"知识库中未提供..."
```

直接搜"独有的功能"几乎不会命中。正确做法是把查询拆成 `["中海达SLAM RTK的功能", "小蝶RTK的功能"]`，分别召回，由下游 LLM 做对比。

本设计把 `QueryRewriteNode` 从"单字符串改写"扩展为"N 条子查询展开"，并把 `ParallelRetrievalNode` 改造为对 N 条子查询真正并行召回 + 两层去重。

## 2. 设计目标

1. 子查询数量 N 可配置（默认 3）
2. RAG 与 WebSearch 都按 N 条子查询并行扇出
3. 召回结果两层去重（id 精确 + 内容 SimHash 近似）
4. 对比类、复合类查询能被 LLM 自动拆分
5. 行为可通过配置完全关闭，回滚到当前单查询路径

## 3. 架构概览

**图拓扑不变**（不新增节点）：

```
INTENT → QUERY_REWRITE → PARALLEL_RETRIEVAL → GENERATE_DRAFT
                          ↑ N 条 RAG + N 条 Web 并发，去重后写入 state
```

**数据流：**

| 阶段 | 现状 | 改造后 |
|---|---|---|
| `QueryRewriteNode` 输出 | `REWRITTEN_QUERY: "单字符串"` | `REWRITTEN_QUERY: primary`（= queries[0]，向后兼容）+ `REWRITTEN_QUERIES: List<String>`（新 key） |
| `ParallelRetrievalNode` 输入 | 读 1 条 query | 读 list；list 空 → 降级 `[REWRITTEN_QUERY]` → `[USER_QUERY]` |
| RAG 扇出 | 1 次 `retrieve(query, domain, topK)` | N 次，每次返回 topK 个 chunk |
| Web 扇出 | 1 次 `search(query)` | N 次 |
| 去重 | 无 | 两层：(a) `DocChunk.id` 精确 (b) 内容 SimHash 汉明距离 ≤ threshold |
| 写入 state | `RAG_CONTEXT: List<DocChunk>`（≤ topK） | 同结构，去重后截断到 `merge-top-k` |

## 4. 组件设计

### 4.1 `RewriteResult` record（新增）

```java
package com.hmoob.supportcopilot.graph.dto;

public record RewriteResult(
    String primary,        // 主改写，写入 REWRITTEN_QUERY，向后兼容
    List<String> queries   // 含 primary 在内的 N 条子查询，queries[0] == primary
) {}
```

### 4.2 `QueryRewriteNode` 重写

复用 `chatClientQueryRewrite` Bean（默认模型）。把当前的"纯文本输出"改为"JSON 结构化输出"，手动 Jackson 解析（与项目其它结构化节点保持一致，不用 `BeanOutputConverter`）。

**新 System prompt（替换 `SYS_QUERY_REWRITE`）：**

```
你是查询改写助手。任务：把用户的客服咨询改写为更适合向量检索的形式，并生成多个子查询以扩大召回。

生成规则：
1. primary：保留原意，去除口语填充词（"我想问一下"、"请问"、"那个"），提取核心实体（产品名、故障现象、错误码），补全为完整的名词短语。与用户输入语言一致。
2. queries：生成 {N} 条用于检索的子查询，第 1 条即 primary，其余 N-1 条按以下策略：
   - 对比类查询（"A 相比 B 有什么 X"/"A 比 B 多什么"）：拆分为分别针对 A 和 B 的独立检索（如"A 的功能"、"B 的功能"），让下游 LLM 比对。
   - 复合问题（"A 的价格和保修期"）：拆分为每个子问题的独立检索。
   - 单一明确查询：补 2-3 条同义改写或更具体/更宽泛的版本，覆盖不同表述。
3. 子查询必须信息完整、可直接用于向量检索，不能是片段。
4. 不要回答用户问题，只做检索问法生成。
5. 与用户输入语言一致。
6. 子查询之间避免内容重复。

输出严格 JSON，不要任何额外文字、引号、前缀：
{"primary": "...", "queries": ["...", "...", "..."]}
```

`{N}` 由配置注入，prompt 在节点构造时拼接。

**User prompt 模板：**

```
领域：{domain}
原始查询：{userQuery}
```

**调用：**

```java
String json = chatClient.prompt()
    .system(systemPrompt)  // 含 {N}
    .user(u -> u.text("领域：{domain}\n原始查询：{query}")
        .param("domain", domainLabel)
        .param("query", userQuery))
    .call()
    .chatResponse().getResult().getOutput().getText();

RewriteResult result = objectMapper.readValue(json, RewriteResult.class);
```

**降级链：**

| 场景 | 输出 |
|---|---|
| `chatClient` 为 null | `(userQuery, [userQuery])` |
| LLM 抛异常 | `(userQuery, [userQuery])` |
| JSON 解析失败 | `(userQuery, [userQuery])` |
| `queries` 解析后为空 | `(userQuery, [userQuery])` |
| `queries` 长度 ≠ N | 按实际长度返回，不强补 |
| `primary` 为空但 `queries` 非空 | `primary = queries.get(0)` |
| `primary` 非空且 `queries` 非空但 `queries[0] != primary` | **以 primary 为准**：`queries.set(0, primary)`，保留剩余 N-1 条 |
| `multi-query.enabled=false` | 走旧逻辑（单字符串改写），不写 `REWRITTEN_QUERIES` |

> **一致性约束**：解析后必须保证 `result.queries().get(0).equals(result.primary())`。下游任何"只用一条查询"的逻辑（如 `ParallelRetrievalNode` 降级、日志、监控）可以直接取 `queries.get(0)`，与 `REWRITTEN_QUERY` 始终一致。

**输出：**

```java
return Map.of(
    StateKeys.REWRITTEN_QUERY, result.primary(),
    StateKeys.REWRITTEN_QUERIES, result.queries()
);
```

### 4.3 `ParallelRetrievalNode` 改造

**输入读取 + 降级链：**

```java
List<String> queries = acc.getRewrittenQueries();
if (CollUtil.isEmpty(queries)) {
    String single = acc.getRewrittenQuery();
    queries = StrUtil.isNotBlank(single) ? List.of(single) : List.of(acc.getUserQuery());
}
queries = queries.stream().filter(StrUtil::isNotBlank).distinct().toList();
if (queries.isEmpty()) {
    return Map.of(StateKeys.RAG_CONTEXT, List.of(), StateKeys.WEB_CONTEXT, List.of());
}
```

**并发模型：**

```java
List<CompletableFuture<List<DocChunk>>> ragFutures = queries.stream()
        .map(q -> supplyRag(q, domain))
        .toList();

List<CompletableFuture<List<WebResult>>> webFutures = parallelEnabled
        ? queries.stream().map(this::supplyWeb).toList()
        : List.of();

try {
    CompletableFuture.allOf(allOf(ragFutures, webFutures)).get(timeoutMs, MILLISECONDS);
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

// 两层去重 + 截断
List<DocChunk> ragFinal = dedup(ragRaw, simhashEnabled, simhashThreshold).stream()
        .limit(mergeTopK)
        .toList();
List<WebResult> webFinal = dedupWebByUrl(webRaw);

// emit events + 写 state（沿用现状）
```

`supplyRag` / `supplyWeb` 内部 try-catch 保证 future 不异常完成（与现状一致）。

### 4.4 两层去重

**第一层：`DocChunk.id` 精确去重**

```java
private List<DocChunk> dedupById(List<DocChunk> chunks) {
    Map<String, DocChunk> byId = new LinkedHashMap<>();
    for (DocChunk c : chunks) {
        if (StrUtil.isBlank(c.getId())) continue;
        byId.putIfAbsent(c.getId(), c);  // 先到先得
    }
    return new ArrayList<>(byId.values());
}
```

`LinkedHashMap` 保留插入顺序，结果稳定可重现。

**第二层：内容 SimHash 近似去重**

```java
private List<DocChunk> dedupBySimHash(List<DocChunk> chunks, int threshold) {
    List<DocChunk> result = new ArrayList<>();
    List<Long> fingerprints = new ArrayList<>();
    for (DocChunk c : chunks) {
        if (StrUtil.isBlank(c.getContent())) continue;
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
```

阈值默认 3（64-bit SimHash，距离 ≤3 视为重复）。

**Web 去重：** URL 精确，不做 SimHash（网页摘要质量参差，误杀风险高）。

```java
private List<WebResult> dedupWebByUrl(List<WebResult> results) {
    Map<String, WebResult> byUrl = new LinkedHashMap<>();
    for (WebResult r : results) {
        if (StrUtil.isBlank(r.getUrl())) continue;
        byUrl.putIfAbsent(r.getUrl(), r);
    }
    return new ArrayList<>(byUrl.values());
}
```

**组合 + 截断：**

```java
private List<DocChunk> dedup(List<DocChunk> raw, boolean simhashEnabled, int threshold) {
    List<DocChunk> afterId = dedupById(raw);
    return simhashEnabled ? dedupBySimHash(afterId, threshold) : afterId;
}
```

### 4.5 `SimhashUtil`（新增工具类）

位置：`support-copilot-common/src/main/java/com/hmoob/supportcopilot/common/text/SimhashUtil.java`

64-bit SimHash，中文按 `[\s，。、,；;！!?？]+` 简单切分。无外部依赖，约 50 行。提供静态方法 `long simhash(String text)`。

### 4.6 StateKeys 新增

```java
public static final String REWRITTEN_QUERIES = "rewrittenQueries";
```

`GraphConfiguration.createKeyStrategyFactory()` 注册 `ReplaceStrategy`。

### 4.7 配置类（新增）

```java
package com.hmoob.supportcopilot.graph.config;

@ConfigurationProperties("agent.graph.retrieval")
public class GraphRetrievalProperties {
    private int poolSize = 8;
    private long timeoutMs = 10000;
    private boolean parallelEnabled = true;
    private int mergeTopK = 10;
    private Simhash simhash = new Simhash();
    private MultiQuery multiQuery = new MultiQuery();

    public static class Simhash {
        private boolean enabled = true;
        private int threshold = 3;
    }

    public static class MultiQuery {
        private boolean enabled = true;
        private int count = 3;
        private double temperature = 0.2;
    }
}
```

`application.yml`：

```yaml
agent.graph.retrieval:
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

### 4.8 `GraphConfiguration` 装配调整

```java
@Bean
public CompiledGraph chatCompiledGraph(
        ...,
        GraphRetrievalProperties retrievalProps,
        @Qualifier("chatClientQueryRewrite") ObjectProvider<ChatClient> rewriteClientProvider,
        @Value("${agent.rag.retrieve-top-k:5}") int ragTopK,  // 顺手绑定硬编码 topK
        ...) {

    QueryRewriteNode queryRewrite = new QueryRewriteNode(
            rewriteClientProvider.getIfAvailable(),
            objectMapper,
            retrievalProps.getMultiQuery());  // 含 enabled/count/temperature

    ParallelRetrievalNode parallelRetrieval = new ParallelRetrievalNode(
            retrieval, webSearchRouter, graphRetrievalExecutor,
            ragTopK,                            // 从 5 改为 ${agent.rag.retrieve-top-k}
            retrievalProps.getMergeTopK(),
            retrievalProps.getTimeoutMs(),
            retrievalProps.isParallelEnabled(),
            retrievalProps.getSimhash());       // 含 enabled/threshold
    ...
}
```

> **顺手修复**：现有硬编码 `topK=5`（`GraphConfiguration:130`）绑到 `${agent.rag.retrieve-top-k}`（yml 已声明 `retrieve-top-k: 20`）。这个值控制"每条子查询召回多少 chunk"，与单查询时代的 `topK` 语义一致。

## 5. 文件清单

| 文件 | 动作 |
|---|---|
| `graph/state/StateKeys.java` | 新增 `REWRITTEN_QUERIES` |
| `graph/state/ChatStateAccessor.java` | 新增 `getRewrittenQueries()` |
| `graph/dto/RewriteResult.java` | **新增** record |
| `graph/node/QueryRewriteNode.java` | **重写**：JSON 结构化输出 + 降级链 |
| `graph/node/ParallelRetrievalNode.java` | **重写**：N 路 fan-out + 两层去重 |
| `graph/config/GraphRetrievalProperties.java` | **新增** `@ConfigurationProperties` |
| `graph/config/GraphConfiguration.java` | 装配新参数；注册新 state key；topK 绑配置 |
| `common/text/SimhashUtil.java` | **新增** 64-bit SimHash |
| `support-copilot-web/src/main/resources/application.yml` | 新增 `merge-top-k`、`simhash.*`、`multi-query.*` |
| `QueryRewriteNodeTest.java` | **新增/扩展** 单元测试 |
| `ParallelRetrievalNodeTest.java` | **新增/扩展** 单元测试 |
| `DedupTest.java`（合并到 ParallelRetrievalNodeTest） | id/SimHash/Web 去重 |
| `SimhashUtilTest.java` | **新增** |

## 6. 测试策略

### 6.1 单元测试

| 测试类 | 覆盖点 |
|---|---|
| `QueryRewriteNodeTest` | (a) LLM 返回合法 JSON → 拆 primary + queries (b) 损坏 JSON → 降级 (c) list 长度 ≠ N → 按实际 (d) chatClient 缺失 → 降级 (e) 比较类查询 fixture（用户给的"中海达 vs 小蝶"） |
| `ParallelRetrievalNodeTest` | (a) 3 子查询 × RAG+Web = 6 future 全成功 (b) 某条子查询抛异常不影响其它 (c) 总超时触发时部分完成 (d) `parallel-enabled=false` 只跑 RAG (e) list 缺失时降级链 (f) `multi-query.enabled=false` 行为同现状 |
| `SimhashUtilTest` | (a) 完全相同文本 fp 一致 (b) 词序打乱汉明距离 ≤3 (c) 完全不同文本距离大 |

### 6.2 端到端验证

发送 `{"sessionId":"1","query":"中海达slam rtk有什么功能是小蝶rtk没有的"}`，断言：

- `REWRITTEN_QUERIES` 含至少 2 条独立子查询
- `RAG_CONTEXT` 不为空（修复用户原始 bug）
- 至少一条 chunk 含"小蝶"或"slam"关键词

如项目无 graph 端到端测试基础设施，降级为 README 手测脚本。

## 7. 兼容性 / 回滚

| 配置 | 行为 |
|---|---|
| `agent.graph.retrieval.multi-query.enabled=false` | `QueryRewriteNode` 走旧逻辑（单字符串改写），不写 `REWRITTEN_QUERIES`；`ParallelRetrievalNode` 见 list 空 → 降级 `[REWRITTEN_QUERY]`；行为完全同当前 |
| `agent.graph.retrieval.simhash.enabled=false` | 只跑 id 去重 |
| `agent.graph.retrieval.parallel-enabled=false` | 仅跑 RAG，跳过 Web（同现状） |
| LLM 展开失败 | `RewriteResult = (userQuery, [userQuery])`，N=1，下游正常 |

回滚方式：把 `multi-query.enabled` 设为 `false` 即可，无需代码改动。

## 8. 日志埋点

```java
log.info("QueryRewriteNode - userQuery={}, domain={}, primary={}, queryCount={}",
        userQuery, domain, primary, queries.size());

log.info("ParallelRetrievalNode - queryCount={}, ragCalls={}, webCalls={}, "
                + "ragRaw={}, webRaw={}, ragAfterDedup={}, webAfterDedup={}, parallelEnabled={}",
        queries.size(), ragFutures.size(), webFutures.size(),
        ragRaw.size(), webRaw.size(), ragFinal.size(), webFinal.size(), parallelEnabled);
```

不打印 queries 全文（敏感信息风险），只打 count 和 primary。

## 9. 风险与监控

1. **线程池容量**：N=3 时需要 6 个并发线程，`pool-size=8` 尚可。若用户调高 `count` 不调高 `pool-size` 会队列堆积。启动时 log.warn 提示，不 fail-fast。
2. **延迟放大**：6 个外部调用 vs 2 个，单 turn p99 可能上升 200-500ms。`timeout-ms` 保持 10000 不变。
3. **LLM 展开质量**：count=3 + temp=0.2 时，模型可能给出 3 条近似查询。SimHash 第二层去重兜底；prompt 已明确"避免重复"。
4. **Token 膨胀**：`merge-top-k=10` vs 当前 5，下游 `GenerateDraft` 输入翻倍。实施后观察是否需要 chunk-level 截断（每个 chunk 只取前 N 字）。

## 10. 不在本次范围

- 不引入 rerank 步骤（YAGNI，用户未要求）
- 不改 Web 检索的查询构造逻辑（仍用同样的 query 文本）
- 不改 `intent_product_spec` 的 slot 定义（用户示例中的 `comparative_product` slot 不是现有 schema，但 multi-query 不依赖它）
- 不重构 `VectorRetrievalService` 接口
