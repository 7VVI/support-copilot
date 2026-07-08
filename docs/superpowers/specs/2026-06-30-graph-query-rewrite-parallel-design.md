# Graph 查询重写 + 并行检索设计

> 日期: 2026-06-30
> 状态: 设计已确认,待写实施计划
> 范围: graph 模块新增 QueryRewriteNode;用 ParallelRetrievalNode 取代现有 RAG → WebSearch 串行链路,实现并发检索;下游草稿生成同时消费两路结果,知识库优先级高于网络搜索

## 1. 背景与目标

当前 `support-copilot-graph` 的检索链路是**串行的**:

```
INTENT → RAG_*(按域名 fan-out 到 3 个节点之一) → [WEB_SEARCH (if needsWebSearch)] → GENERATE_DRAFT
```

问题:
- `RagNode` 和 `WebSearchNode` 都直接读取原始 `userQuery`,口语化、含填充词,检索精度受损
- WebSearch 在 RAG 之后串行执行,链路延迟累加
- `webContext` 已写入 state(`WebSearchNode` 已存在),但 `GenerateDraftNode` / `LlmDraftStrategy` **从不读取**,网络检索结果实际未参与答案生成
- 按域名 fan-out 出 3 个 `RagNode` 实例,拓扑冗余(domain 完全可从 state 读取)

**目标:**
1. 在 INTENT 之后、检索之前新增 `QueryRewriteNode`,基于 LLM 把用户口语化查询改写为更适合检索的形式(单一共享查询,RAG 与 WebSearch 共用)
2. 用单个 `ParallelRetrievalNode` 取代 3 个 RagNode + WebSearchNode + `routeAfterRag` 后置路由,内部以 `CompletableFuture` 总是并发执行 RAG 与 WebSearch(不再读 `intent.needsWebSearch`,全局开关 `agent.graph.retrieval.parallel-enabled=false` 才跳过 WebSearch)
3. `GenerateDraftNode` / `DraftInput` / `LlmDraftStrategy` 消费 `webContext`,prompt 中显式标注"知识库为主依据、网络为补充依据",冲突时以知识库为准
4. 清理冗余:删除 `RagNode`、`WebSearchNode`、3 个域名 RagNode 实例、`routeAfterRag`、`routeByIntent` 的域名 fan-out 分支

**非目标:**
- 不引入 LangChain4j / LangGraph4j(Spring AI Alibaba Graph 1.1.2.0 已经选定)
- 不使用 SAA 内部 `ParallelNode`(非公开 API,跨版本不保证)
- 不为 OOD / CLARIFY 短路分支做查询重写(它们直接走 `intent.reply`,无需检索)
- 不做加权分数融合(RAG 与 WebSearch 分数体系不同,见下文讨论)
- 不改 `VectorRetrievalService` / `WebSearchRouter` 接口
- 不实现"KB 无结果才查 Web"的条件触发(用户已确认并行优先级用 prompt 标注实现)

## 2. 关键约束与前置调查

### 2.1 SAA Graph 1.1.2.0 无原生并行

通过反编译 `spring-ai-alibaba-graph-core` 1.1.2.0 jar 确认:

- `StateGraph` 公开 API 仅 `addNode` / `addEdge` / `addConditionalEdges` / `compile`
- `EdgeAction.apply(state) → String`(返回**单个**目标 key,不是列表)
- `addConditionalEdges(node, edge, Map<String, String>)` 中 Map 的 value 都是单个节点名,无法 fan-out
- `com.alibaba.cloud.ai.graph.internal.node.ParallelNode` 存在但在 `internal` 包,**无公开 builder 暴露**,不可用
- `CompiledGraph.invoke(Map)` 同步阻塞,`stream(...)` 是协作式 generator,都不是真并行

**结论:** 唯一可行方案是用一个 `NodeAction` 节点包裹 `CompletableFuture.allOf(...)`,在节点内部并发调用两个 service。

### 2.2 State key 必须显式注册

SAA 1.1.x `OverAllState.updateState(Map)` 会按 `KeyStrategyFactory` 中预注册的 key 集合过滤,**未注册的 key 被静默丢弃**(`GraphConfiguration.java:182-185` 注释已说明)。

新增任何 state key 必须同步:
1. `StateKeys.java` 中加常量
2. `GraphConfiguration#createKeyStrategyFactory()` 中注册 `ReplaceStrategy`

### 2.3 `webContext` 已存在但未被消费

`WEB_CONTEXT` key 已注册(`GraphConfiguration.java:196`),`ChatStateAccessor.getWebContext()` 已实现(`state/ChatStateAccessor.java:44-54`),`WebSearchNode` 已写入 `webContext`,但 **`GenerateDraftNode` / `DraftInput` / `LlmDraftStrategy` 从未读取**。本次设计把它接入 draft 链路。

### 2.4 ChatClient 现状

`support-copilot-web/.../ChatClientConfiguration.java` 中已存在 5 个 ChatClient bean(共用同一个 DashScope ChatModel):

- `chatClient`(@Primary,无 system prompt)
- `chatClientAftersales` / `chatClientTech` / `chatClientProduct`(域名专用)
- `chatClientReflection`

模式统一:`buildDomainClient(provider, systemPrompt, label)`,`ChatModel` 缺失时返回 null,下游用 `ObjectProvider` 兜底。

本次新增第 6 个 bean `chatClientQueryRewrite`,沿用同样的构造模式。

## 3. 架构

### 3.1 新图拓扑

**当前:**
```
START → LOAD_HISTORY → INTENT
                    → [OOD | CLARIFY | RAG_AFTERSALES | RAG_TECH | RAG_PRODUCT]
RAG_* → [WEB_SEARCH (needsWebSearch) | GENERATE_DRAFT]
WEB_SEARCH → GENERATE_DRAFT → REFLECT → [RETRY | FINALIZE] → END
```

**新:**
```
START → LOAD_HISTORY → INTENT
                    → [OOD | CLARIFY | QUERY_REWRITE]
QUERY_REWRITE → PARALLEL_RETRIEVAL → GENERATE_DRAFT → REFLECT → [RETRY | FINALIZE] → END
OOD / CLARIFY 短路 → FINALIZE (保持不变)
```

变化:
- 删除 `NODE_RAG_AFTERSALES / NODE_RAG_TECH / NODE_RAG_PRODUCT / NODE_WEB_SEARCH`
- 删除 `routeAfterRag` 及其条件边
- `routeByIntent` 不再 fan-out 到 3 个域名节点,所有"正常域"统一指向 `NODE_QUERY_REWRITE`(OOD / CLARIFY 分支保留)
- 新增 `NODE_QUERY_REWRITE`、`NODE_PARALLEL_RETRIEVAL` 两个节点和相应边

`routeByIntent` 改造后的判定顺序:
1. `intent == null` 或 `finalLayer == OOD` → `NODE_OOD`
2. `needUserResponse == true` → `NODE_CLARIFY`
3. 否则 → `NODE_QUERY_REWRITE`(domain 留在 state 里,后续节点自取)

### 3.2 QueryRewriteNode

**文件:** `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/QueryRewriteNode.java`

**输入(state):**
- `userQuery`(`String`,必读)
- `intentResult.domain`(`BusinessDomainEnum`,作为重写上下文提示,可空)

**LLM 调用:** 通过专用 `chatClientQueryRewrite` ChatClient bean。

**System prompt:**
```
你是查询重写助手。任务:把用户的客服咨询改写为更适合检索的形式。
要求:
1. 保留原意,不要回答用户问题
2. 去除口语化填充词("我想问一下"、"请问"、"那个"等)
3. 提取核心关键词和实体(产品名、故障现象、错误码)
4. 必要时补全为更完整的名词短语
5. 与用户输入语言一致(中文输入输出中文)
6. 只输出改写后的查询,不要任何解释、引号、前缀
```

**User prompt 模板:**
```
领域:{domain 中文名,例如"售后"}
原始查询:{userQuery}
改写后的查询:
```

`BusinessDomainEnum → 中文名` 映射在 `QueryRewriteNode` 内部用 `switch` 或小型 `Map` 维护(`AFTERSALES → "售后"`,`TECH → "技术"`,`PRODUCT → "产品"`,null/默认 → `"通用"`)。映射不放在 enum 类里,避免污染领域模型。

**输出(state 更新):**
```java
Map.of(StateKeys.REWRITTEN_QUERY, rewrittenQuery)
```

**降级策略:**
- `chatClientQueryRewrite` 缺失(无 api-key) → 直接用 `userQuery` 作为 `rewrittenQuery`,记 warn 日志
- LLM 调用异常 → 同上
- LLM 返回空字符串 / 全空白 → 同上

**为什么单独的 ChatClient 而不是复用 @Primary `chatClient`:** system prompt 是"重写助手"角色,与默认无 prompt 的通用 client 用途不同;同时与现有 4 个域名 client 的模式保持一致(`buildDomainClient(provider, systemPrompt, label)`),便于统一管理。

### 3.3 ParallelRetrievalNode

**文件:** `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/ParallelRetrievalNode.java`

**输入(state):**
- `rewrittenQuery`(优先,fallback 到 `userQuery`)
- `intentResult.domain`(`BusinessDomainEnum`)
- ~~`intentResult.needsWebSearch`~~ — **不再读取**(实测 catalog 中只有 1 个 intent 标了 true,绝大多数 query 都该联网补充;保留字段但 ParallelRetrievalNode 不再用它做 gate)

**依赖(构造注入):**
- `VectorRetrievalService retrievalService`
- `WebSearchRouter webSearchRouter`
- `Executor graphRetrievalExecutor`(专用线程池 bean)
- `int topK`(构造时传入,默认 5)
- `long timeoutMs`(构造时传入,默认 10000)

**核心流程:**
```
1. 取 query = rewrittenQuery != null ? rewrittenQuery : userQuery
2. 提交 RAG 任务到 executor: CompletableFuture.supplyAsync(() -> {
       try { return retrievalService.retrieve(query, domain, topK); }
       catch (Exception e) { log.warn; return List.of(); }
   }, executor)
3. 若 parallelEnabled=true,提交 WebSearch 任务: CompletableFuture.supplyAsync(() -> {
       try {
           WebSearchRequest req = new WebSearchRequest();
           req.setQuery(query);
           WebSearchResponse resp = webSearchRouter.search(req);
           return resp.getResults();  // 失败时 router 返回 WebSearchResponse.fail,results 为空
       } catch (Exception e) { log.warn; return List.of(); }
   }, executor)
   否则 webFuture = CompletableFuture.completedFuture(List.of())
4. CompletableFuture.allOf(ragFuture, webFuture).get(timeoutMs, MILLISECONDS)
   - TimeoutException → 不抛;getNow(List.of()) 拿已完成的真实结果,未完成的返回空
5. 发射 SSE 事件:
   - "rag" 事件(格式同原 RagNode):{sources, domain, count}
   - "web" 事件(仅当 parallelEnabled=true):{count, results}
6. 返回 Map.of("ragContext", ragResults, "webContext", webResults)
```

**容错原则:** 永不抛异常。任一子任务失败 / 超时 → 对应结果为空列表,另一路正常返回。

### 3.4 线程池 Bean

**位置:** 新增 `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphExecutorConfiguration.java`(独立配置类,职责单一)

```java
@Configuration
public class GraphExecutorConfiguration {

    @Bean(destroyMethod = "shutdown")
    public ExecutorService graphRetrievalExecutor(
            @Value("${agent.graph.retrieval.pool-size:8}") int poolSize) {
        ThreadFactory tf = new CustomizableThreadFactory("graph-retrieval-");
        return Executors.newFixedThreadPool(poolSize, tf);
    }
}
```

- 命名:`graph-retrieval-N`(便于线程 dump 定位)
- `destroyMethod = "shutdown"`:Spring 容器关闭时优雅退出(默认 awaitTermination 不到,但 SAA 节点调用都在请求链路内,关闭时通常无活跃任务)
- 配置:`agent.graph.retrieval.pool-size`(默认 8)
- 不引 `@Async` / `@EnableAsync`(项目用编程式 `CompletableFuture`,与现有代码风格一致)

### 3.5 ChatClient Bean 新增

在 `support-copilot-web/.../ChatClientConfiguration.java` 中新增:

```java
private static final String SYS_QUERY_REWRITE =
        "你是查询重写助手。任务:把用户的客服咨询改写为更适合检索的形式。" +
        "要求:1.保留原意,不要回答用户问题;2.去除口语化填充词;" +
        "3.提取核心关键词和实体(产品名、故障现象、错误码);" +
        "4.必要时补全为更完整的名词短语;5.与用户输入语言一致;" +
        "6.只输出改写后的查询,不要任何解释、引号、前缀。";

@Bean("chatClientQueryRewrite")
public ChatClient chatClientQueryRewrite(ObjectProvider<ChatModel> chatModelProvider) {
    return buildDomainClient(chatModelProvider, SYS_QUERY_REWRITE, "queryRewrite");
}
```

## 4. State 改动

### 4.1 `StateKeys.java` 新增

```java
public static final String REWRITTEN_QUERY = "rewrittenQuery";
```

### 4.2 `GraphConfiguration#createKeyStrategyFactory()` 注册

```java
strategies.put(StateKeys.REWRITTEN_QUERY, strategy);
```

### 4.3 `ChatStateAccessor` 新增 getter

```java
public String getRewrittenQuery() {
    return StateValueReader.get(state, StateKeys.REWRITTEN_QUERY);
}
```

`USER_QUERY` 不动,`getUserQuery()` 保留——`GenerateDraftNode` 仍然回答用户的原始问题(LLM 看到的是 `userQuery`,不是重写后的版本,避免回答偏移)。

## 5. Draft 链路改造

### 5.1 `DraftInput.java` 新增字段

```java
private List<WebResult> webContext;  // 可空
```

### 5.2 `GenerateDraftNode` 读取 webContext

构造 `DraftInput` 时:
```java
DraftInput input = DraftInput.builder()
        .userQuery(acc.getUserQuery())
        .ragContext(acc.getRagContext())
        .webContext(acc.getWebContext())  // 新增
        .domain(domain)
        .previousDraft(...)
        .reflectionFeedback(...)
        .build();
```

### 5.3 `LlmDraftStrategy.buildUserPrompt` 改造

新 prompt 结构:

```
用户问题:{userQuery}

【主依据 - 知识库】(请优先使用,权威准确)
[1] 标题:内容
[2] 标题:内容
...

【补充依据 - 网络搜索】(仅当主依据不足时参考,注意甄别时效性)
[1] 标题:内容(来源:xxx)
...

请基于上述资料回答。直接给答案,不要重复问题,不要"根据知识库"之类的前言。
当主依据与网络依据冲突时,以主依据为准。资料不足时坦诚说明并建议联系人工客服。
```

**边界处理:**
- 两路都为空 → 仍发 prompt,两段都显示"(无)",由 LLM 按 system prompt 走"坦诚说明"路径
- `webContext` 为空 → 省略"补充依据"段(避免 prompt 中出现"网络搜索:(无)"误导 LLM)
- 重试场景(`previousDraft` 非空)→ 保持原有"上一版草稿 / 评审反馈"逻辑,不变

Web 条目格式化:
```java
String title = wr.getTitle() != null ? wr.getTitle() : "";
String source = wr.getUrl() != null ? wr.getUrl() : "";
return "[" + (i + 1) + "] " + title + ":" + wr.getContent() + "(来源:" + source + ")";
```

(具体字段名以 `WebResult` 实际签名为准,实施时核对。)

### 5.4 `StubDraftStrategy` 不动

保持只拼 RAG。它是 api-key 缺失时的兜底,WebSearch 在 api-key 缺失场景下也大概率不可用,无必要扩展。

## 6. 清理(死代码删除)

| 删除项 | 文件 | 说明 |
|---|---|---|
| `RagNode` 类 | `node/RagNode.java` | 整文件删除,逻辑并入 `ParallelRetrievalNode` |
| `WebSearchNode` 类 | `node/WebSearchNode.java` | 整文件删除,逻辑并入 `ParallelRetrievalNode` |
| `NODE_RAG_AFTERSALES/TECH/PRODUCT` 常量 | `GraphConfiguration.java:63-65` | 替换为 `NODE_QUERY_REWRITE` / `NODE_PARALLEL_RETRIEVAL` |
| `NODE_WEB_SEARCH` 常量 | `GraphConfiguration.java:69` | 删除 |
| 3 个 `ragAftersales/ragTech/ragProduct` 实例化 | `GraphConfiguration.java:124-126` | 删除 |
| `webSearch` 实例化 | `GraphConfiguration.java:130` | 删除 |
| `afterRagRoutes` | `GraphConfiguration.java:146-148` | 删除 |
| `routeAfterRag` 方法 | `GraphConfiguration.java:251-257` | 删除 |
| `routeByIntent` 中 3 个域名分支 | `GraphConfiguration.java:232-239` | 改为统一指向 `NODE_QUERY_REWRITE` |
| `addNode` 3 个 RAG + 1 个 WebSearch | `GraphConfiguration.java:154-158` | 替换为 `addNode(QUERY_REWRITE)` + `addNode(PARALLEL_RETRIEVAL)` |
| `addConditionalEdges` 3 个 RAG 后置 + `addEdge(WEB_SEARCH → GENERATE_DRAFT)` | `GraphConfiguration.java:165-168` | 替换为 `addEdge(QUERY_REWRITE → PARALLEL_RETRIEVAL)`, `addEdge(PARALLEL_RETRIEVAL → GENERATE_DRAFT)` |

`IntentRecognizeNode` / `LoadHistoryNode` / `GenerateDraftNode` / `ReflectNode` / `FinalizeNode` 不动。

## 7. 配置项

新增配置(均带默认值,不配也能跑):

```yaml
agent:
  graph:
    retrieval:
      pool-size: 8              # 线程池大小
      timeout-ms: 10000         # 单次并行检索整体超时
      parallel-enabled: true    # 是否启用并行(可关,降级到只用 RAG 跳过 Web,用于灰度)
```

`parallel-enabled=false` 时,`ParallelRetrievalNode` 仍执行 RAG,但 WebSearch 那条 future 直接返回空列表(等价于"只跑 RAG"),不破坏图结构。这是全局灰度降级开关,也是当前**唯一**的 WebSearch opt-out 机制(per-intent 的 `needsWebSearch` 字段不再被 ParallelRetrievalNode 读取)。

## 8. 测试策略

### 8.1 单测

| 测试类 | 覆盖点 |
|---|---|
| `QueryRewriteNodeTest` | LLM 正常返回 / ChatClient 缺失 / LLM 抛异常 / 返回空字符串,均能写入 `rewrittenQuery` 且 fallback 到 `userQuery` |
| `ParallelRetrievalNodeTest` | (a) 两路都成功;(b) WebSearch 抛异常,RAG 正常;(c) RAG 抛异常,WebSearch 正常;(d) `needsWebSearch=false`,只跑 RAG;(e) 超时,返回已完成的部分 |
| `LlmDraftStrategyTest` | (a) 两路都有内容时,prompt 中"主依据"在前、"补充依据"在后;(b) `webContext` 为空时,无"补充依据"段;(c) `parallel-enabled=false` 时仅 RAG 段 |
| `GraphConfigurationTest` | 编译 CompiledGraph 不抛异常;`KeyStrategyFactory` 包含 `REWRITTEN_QUERY` |

### 8.2 集成 / 手测

- 启动 web 应用,发起 `needsWebSearch=true` 的咨询(例如"近期有什么新的 XX 产品动态"),验证:
  - SSE 事件流中 `rag` 和 `web` 都有(count > 0)
  - 最终答案中知识库内容优先
  - 网络内容仅在知识库不足时被引用
- 关掉 WebSearch provider(配置 stub),验证 `webContext` 为空时 `LlmDraftStrategy` 不输出"补充依据"段

### 8.3 不写 e2e

- M5/M6 阶段未建立端到端测试框架,YAGNI

## 9. 风险与权衡

| 风险 | 评估 | 缓解 |
|---|---|---|
| LLM 重写偏离原意,导致检索不到 | 中 | 重写 prompt 强约束"保留原意";`GenerateDraftNode` 仍用原始 `userQuery` 作答,答案不会因重写偏移 |
| `CompletableFuture` 线程池打满 | 低 | 池大小 8 + 超时 10s;实际并发量取决于 QPS,生产可调 |
| `allOf().get(timeoutMs)` 超时后两路都丢 | 低 | 实现中用 `isDone()` 判断,已完成的那路正常拿结果,只有未完成的算超时 |
| WebSearch 失败影响主链路 | 低 | WebSearch 那条 future 内部 try-catch,失败返回空列表;router 已有同样设计 |
| 删除 `RagNode`/`WebSearchNode` 后老调试代码引用 | 低 | grep 全仓确认无外部引用(仅 `GraphConfiguration` 引用) |
| SAA Graph 后续版本若支持原生并行,本次方案显得冗余 | 低 | 用 `CompletableFuture` 是 Java 标准做法,跨版本无影响;后续可平滑迁移到原生 API |

## 10. 实施顺序提示

(详细步骤由后续 writing-plans 产出,此处仅为 spec 完整性)

1. 新增 `StateKeys.REWRITTEN_QUERY` + 注册 + `ChatStateAccessor.getRewrittenQuery()`
2. 新增 `chatClientQueryRewrite` bean
3. 实现 `QueryRewriteNode` + 单测
4. 新增 `GraphExecutorConfiguration` + 线程池 bean
5. 实现 `ParallelRetrievalNode` + 单测
6. `DraftInput` 加 `webContext`,`GenerateDraftNode` 读取,`LlmDraftStrategy.buildUserPrompt` 改造 + 单测
7. 改造 `GraphConfiguration`:替换节点、边、路由
8. 删除 `RagNode` / `WebSearchNode`
9. 配置项接入 `application.yml`
10. 集成手测验证
