# Support Copilot 企业级智能助手 - 设计文档

> **版本**：v1.0
> **日期**：2026-06-27
> **状态**：已与业务方对齐，进入实施阶段
> **范围**：MVP + Online Search + Reflection（企业级单体多模块）

---

## 0. 背景与目标

### 0.1 业务目标

构建一个企业级智能助手，覆盖三大业务域：

1. **售后服务**：产品故障排查、使用问题咨询
2. **技术服务**：技术文档检索与解释、API 用法
3. **产品咨询**：公司产品规格、价格、对比

### 0.2 技术目标

- 基于 `Spring Boot 3.x` + `Spring AI Alibaba`（DashScope）+ `Spring AI Alibaba Graph`
- 借鉴 [spring-ai-alibaba/deepresearch](https://github.com/spring-ai-alibaba/deepresearch) 的 Graph 编排实践
- 内置意图识别分层路由（L1-L4 + OOD）
- 具备 RAG、Online Search、Reflection 三大 Agent 机制
- 上下文管理完善，多轮对话稳定
- 未来可扩展（业务域、Provider、策略）

### 0.3 非目标（明确划界）

本次 MVP 不包含：

- 多租户、RBAC、SSO
- 前端 UI（仅提供 REST/SSE API）
- 流量管控、配额、计费
- 主动推送、定时任务
- 多模态（图片/语音）
- 模型微调、向量库再训练

---

## 1. 架构总览

### 1.1 数据流（顶层）

```
                                  ┌─────────────────────────────────────────┐
                                  │            API Layer (web module)        │
                                  │   POST /api/chat  (SSE streaming)        │
                                  │   POST /api/chat/sync                    │
                                  │   GET  /api/session/{id}/history         │
                                  └────────────────┬────────────────────────┘
                                                   │
                                  ┌────────────────▼────────────────────────┐
                                  │        Graph Orchestrator (graph)        │
                                  │   StateMachine: chat_state               │
                                  │   - session_id, query, history,          │
                                  │     intent_result, rag_context,          │
                                  │     web_context, draft_answer,           │
                                  │     reflection_score, final_answer       │
                                  └────────────────┬────────────────────────┘
                                                   │
        ┌──────────────────────────────────────────┼──────────────────────────────────┐
        │                                          │                                  │
┌───────▼─────────┐                      ┌─────────▼─────────┐               ┌────────▼────────┐
│  intent module   │                      │   rag module       │               │  search module  │
│  L1 TRIE         │                      │  ingestion pipeline│               │  WebSearchProv  │
│  L2 Milvus       │                      │  + retrieval       │               │  (Stub impl)    │
│  L3 LLM classify │                      │  + rerank          │               │  → Tavily hook  │
│  L4 clarify      │                      │  3 collections:    │               └────────┬────────┘
│  OOD handler     │                      │  aftersales/tech/  │                        │
└──────────────────┘                      │  product           │                        │
                                          └─────────┬──────────┘                        │
                                                    │                                   │
                                          ┌─────────▼──────────────────────────────────▼┐
                                          │           reflection module                  │
                                          │   Scorer (LLM judge) → Rewriter (if low)     │
                                          │   max_retry = 2                              │
                                          └─────────────────────────────────────────────┘
```

### 1.2 模块清单（9 个 Maven 子模块）

| 模块 | 职责 | 关键依赖 |
|------|------|----------|
| **support-copilot-parent** | pom 聚合 + 依赖版本管理 | - |
| **support-copilot-common** | 全局异常、枚举、Result 包装、Hutool/工具类、常量 | hutool, lombok |
| **support-copilot-domain** | 实体（DialogState、Intent、DocumentChunk）、DTO（BO/VO/Query）、枚举 | common |
| **support-copilot-intent** | L1 TRIE / L2 Milvus retrieve / L3 LLM / L4 clarify / OOD，5 个 NodeAction 实现 | domain, ahocorasick, spring-ai-alibaba |
| **support-copilot-rag** | 文档 ingestion (PDF/MD/HTML) + Milvus 3 collection 检索 + rerank | domain, milvus, tika, jsoup |
| **support-copilot-search** | WebSearchProvider 接口 + Stub 实现 + 预留 Tavily/Bing 适配位 | domain |
| **support-copilot-reflection** | Self-Refine 评分 + 重写，`ReflectionStrategy` 接口 | domain, spring-ai-alibaba |
| **support-copilot-graph** | Spring AI Alibaba Graph 编排：节点注册、边、条件路由、状态 schema | intent, rag, search, reflection |
| **support-copilot-web** | 启动类 + Controller + 配置 + Dockerfile | graph |

### 1.3 依赖方向（强制单向）

```
web → graph → {intent, rag, search, reflection} → domain → common
```

- 任何模块禁止反向依赖
- `graph` 是唯一知道"全链路"的模块
- `intent/rag/search/reflection` 互不依赖，可独立测试

### 1.4 三大业务域的承载方式

不在模块层拆分业务域（避免模块爆炸），而是通过：

- **RAG Milvus collection 维度**：`kb_aftersales` / `kb_tech` / `kb_product`
- **Intent 目录 YAML**：`intent-catalog.yaml` 中每个 intent 打 `domain` 标签
- **Domain 专家 prompt**：`graph` 模块里维护 3 套 system prompt 模板

新增业务域（如"售后政策咨询"）只需：在 YAML 加 intent + 在 Milvus 建 collection + 加 prompt 模板，**不动模块结构**。

---

## 2. Graph 编排与意图识别

### 2.1 Graph 状态 schema

Spring AI Alibaba Graph 用 `OverAllState`（基于 `Map<String, Object>`）作为节点间共享的状态容器。我们在其上提供强类型访问器 `ChatState`，state key 用常量类 `StateKeys` 管理，避免魔法字符串。

```java
public final class StateKeys {
    public static final String SESSION_ID = "sessionId";
    public static final String USER_QUERY = "userQuery";
    public static final String HISTORY = "history";
    public static final String INTENT_RESULT = "intentResult";
    public static final String CLARIFY_QUESTION = "clarifyQuestion";
    public static final String RAG_CONTEXT = "ragContext";
    public static final String WEB_CONTEXT = "webContext";
    public static final String DRAFT_ANSWER = "draftAnswer";
    public static final String REFLECTION_SCORE = "reflectionScore";
    public static final String REFLECTION_FEEDBACK = "reflectionFeedback";
    public static final String RETRY_COUNT = "retryCount";
    public static final String FINAL_ANSWER = "finalAnswer";
    public static final String FINAL_LAYER = "finalLayer";
    public static final String NEED_USER_RESPONSE = "needUserResponse";
}

/** OverAllState 的强类型访问器（不持有状态，仅包装读取/写入） */
public class ChatState {
    private final OverAllState state;
    public ChatState(OverAllState s) { this.state = s; }

    public String getUserQuery() { return state.value(StateKeys.USER_QUERY, ""); }
    public void setUserQuery(String q) { state.registerKeyAndValue(StateKeys.USER_QUERY, q); }
    // ... 其余字段的 getter/setter
}
```

**状态字段语义：**

| 字段 | 类型 | 说明 |
|------|------|------|
| `sessionId` | String | 会话 ID |
| `userQuery` | String | 当前轮用户输入 |
| `history` | `List<Message>` | 多轮历史（从 Redis 取） |
| `intentResult` | `IntentResult` | 意图识别结果（finalLayer, intentId, confidence, slots, needClarify） |
| `clarifyQuestion` | String | L4 触发时的反问 |
| `ragContext` | `List<DocChunk>` | RAG 检索结果（top-k chunk） |
| `webContext` | `List<WebResult>` | 联网搜索结果 |
| `draftAnswer` | String | 当前草稿答案 |
| `reflectionScore` | Integer | 0-10 |
| `reflectionFeedback` | String | 评审反馈 |
| `retryCount` | Integer | reflection 重试次数，初值 0 |
| `finalAnswer` | String | 最终答案 |
| `finalLayer` | `LayerEnum` | 终结在哪一层 |
| `needUserResponse` | Boolean | 是否需要用户继续回应 |

### 2.2 节点清单（10 个 NodeAction）

| 节点 ID | 模块 | 职责 | 关键产出 |
|---------|------|------|----------|
| `load_history` | graph | 从 Redis 加载会话历史 | history |
| `intent_recognize` | intent | 跑 L1→L2→L3→L4 cascade | intentResult |
| `rag_aftersales` | rag | 检索 kb_aftersales collection | ragContext |
| `rag_tech` | rag | 检索 kb_tech collection | ragContext |
| `rag_product` | rag | 检索 kb_product collection | ragContext |
| `web_search` | search | 调用 WebSearchProvider | webContext |
| `generate_draft` | graph | 拼 prompt → LLM 生成草稿 | draftAnswer |
| `reflect` | reflection | LLM judge 打分 + 反馈 | reflectionScore, reflectionFeedback |
| `finalize` | graph | 写 Redis 历史 + PostgreSQL 归档 | finalAnswer |

> **路由说明**：意图分发（AFTERSALES/TECH/PRODUCT/OOD/CLARIFY）通过 Spring AI Alibaba Graph 的 **conditional edge** 实现（`Edge.condition(...)`），不需要单独的"路由节点"。重试循环同理。下文图示中的 `route_by_intent` 只是图示占位，实际是边的条件谓词。

### 2.3 边与条件路由（核心逻辑）

```
START
  ↓
load_history
  ↓
intent_recognize
  ↓
┌───────────── route_by_intent (conditional) ─────────────┐
│                                                          │
├─ intentResult.finalLayer == OOD ───────────────→ finalize (直接拒答)
│
├─ intentResult.finalLayer == L4_CLARIFY && needUserResponse
│        └──────────────→ finalize (输出 clarifyQuestion)
│
├─ intentResult.domain == AFTERSALES  ──→ rag_aftersales
├─ intentResult.domain == TECH        ──→ rag_tech
└─ intentResult.domain == PRODUCT     ──→ rag_product

rag_*  ──→  web_search (条件: intentResult.needsWebSearch)
                                            ↓
                                       generate_draft
                                            ↓
                                       reflect
                                            ↓
                                  ┌── conditional ──┐
                                  │                  │
                            score >= 7.0       score < 7.0 && retry < 2
                                  │                  │
                              finalize          generate_draft (重试,带 feedback)
                                                     ↓
                                                   reflect
                                                     ↓
                                                   ... (最多 2 次重试后强制 finalize)
```

### 2.4 关键设计点

**(a) 意图识别作为单个 Graph 节点，而非 5 个节点**

L1→L2→L3→L4 内部 cascade 是 `intent` 模块的私事，对 graph 层透明。graph 只看最终 `IntentResult`：意图是什么、是否需要澄清、走哪个域。

好处：graph 图更简洁；intent 模块可以独立优化 cascade 而不动 graph。

**(b) Web search 的触发条件**

不是每个 query 都联网（成本/延迟），用 intent 的 `needsWebSearch` 字段控制：

- 产品咨询 + 用户提到"最新"/"近期" → 触发
- 售后问题排查 + RAG 命中 0 个 → 触发（兜底）
- 默认不触发

**(c) Reflection 重试的上界**

- `maxRetry = 2`（共最多 3 次生成）
- 重试时把 `reflectionFeedback` 拼进 prompt：`"上一版问题:{feedback}，请改进"`
- 重试用尽仍低分，强制 finalize 并附加 Disclaimer："此回答未经充分验证，建议联系人工"

**(d) 话题转移（迁移自原 markdown 的 L4 子流程）**

原方案在 L4 内部用 sentinel `TOPIC_SHIFT:xxx` 处理，迁移到 graph 后改成：

- `intent` 节点检测到话题转移 → 直接返回新 intent，跳过 L4 clarify 子流程
- graph 层根据 `intentResult.isTopicShift` 决定是否清空 history 后重跑

---

## 3. RAG 子系统

### 3.1 文档 Ingestion Pipeline

```
[源文件]                   [解析器]                [清洗/转换]            [切块]                [Embedding]              [Milvus]
PDF (.pdf)        ──→     Tika        ──┐
Markdown (.md)    ──→     直接读      ──┼──→  统一转 Markdown  ──→  语义切块     ──→    DashScope         ──→    写入对应
HTML (.html)      ──→     Jsoup       ──┘                        (保留标题层级)        text-embedding-v3         collection
```

**核心组件（在 `rag` 模块）：**

| 组件 | 职责 |
|------|------|
| `DocumentParser` | 接口，按文件类型分发；策略模式 |
| `PdfParser` / `MarkdownParser` / `HtmlParser` | 三个实现 |
| `DocumentCleaner` | 去除页眉页脚、导航栏、广告；保留标题层级 |
| `SemanticChunker` | 基于 Markdown 标题 + 滑动窗口（默认 chunkSize=512, overlap=64） |
| `EmbeddingService` | 封装 DashScope EmbeddingClient，批量 embed |
| `MilvusIngester` | 写入 Milvus，每个业务域一个 collection |
| `IngestionPipeline` | 编排：parser → cleaner → chunker → embed → ingester |

### 3.2 Metadata schema（每个 chunk 必带）

```json
{
  "doc_id": "product_manual_v3",
  "domain": "PRODUCT",
  "source_url": "...",
  "source_path": "...",
  "title_h1": "产品 A 用户手册",
  "title_h2": "第二章 安装",
  "title_h3": "2.1 电源连接",
  "chunk_index": 17,
  "page_number": 23,
  "ingested_at": "2026-06-27"
}
```

### 3.3 Milvus Collection 设计

| Collection 名 | dim | index | distance | 用途 |
|---------------|-----|-------|----------|------|
| `kb_aftersales` | 1024 | HNSW | Cosine | 售后 FAQ、故障排查手册 |
| `kb_tech` | 1024 | HNSW | Cosine | 技术文档、API 手册 |
| `kb_product` | 1024 | HNSW | Cosine | 产品规格、价格、对比 |
| `kb_global` | 1024 | HNSW | Cosine | 跨域/兜底检索 |

**为什么不用单一 collection + domain 过滤？**

- 单 collection 在 100w+ chunk 时过滤性能下降
- 各业务域可独立调参（不同 top-k、不同 similarity 阈值）
- 权限隔离（未来可能某些 collection 仅内部可见）

### 3.4 检索策略（三层）

**L1 关键词预筛**（用 intent 模块的 AC Trie）

- 复用已构建的 trie，命中关键词的 chunk 优先
- 目的：解决纯向量检索对专有名词（产品型号、错误码）的不敏感

**L2 向量召回**

```java
SearchRequest.builder()
    .query(query)
    .topK(20)
    .similarityThreshold(0.55)
    .build();
```

**L3 Rerank（精排 top-20 → top-5）**

- 用 DashScope 的 `gte-rerank` 模型（或 LLM judge 兜底）
- 输出最终 5 个 chunk 作为 `ragContext`

### 3.5 RAG 检索触发条件

不是所有路径都走 RAG。Graph 中 `rag_*` 节点内部判断：

| 场景 | 行为 |
|------|------|
| 售后/技术/产品 域 + 用户问"是什么/怎么做" | 走 RAG |
| 售后域 + 用户问"最新政策" | RAG + Web search 都走 |
| intent.finalLayer == L1_RULE（强关键词命中） | RAG 可选，不强制 |

### 3.6 文档热更新

提供内部 HTTP 接口（不在公网暴露）：

```
POST   /internal/ingest            上传单个文档
POST   /internal/ingest/batch      批量
DELETE /internal/ingest/{doc_id}   按 doc_id 删除
POST   /internal/reseed            重新全量灌入
```

热更新时通过 `@Async` 异步执行，避免阻塞请求。

### 3.7 关键设计取舍

**(a) 为什么切块保留标题层级？**

拼接 prompt 时还原 chunk 的"上下文位置"：

```
[来源: 产品A用户手册 > 第二章 安装 > 2.1 电源连接]
正文: 请使用原装电源适配器,输入电压 100-240V...
```

LLM 回答时能自然引用"参见用户手册第 2.1 节"。

**(b) 为什么用 HNSW 而非 IVF_FLAT？**

- HNSW 查询延迟更稳定（< 50ms），适合在线交互
- IVF_FLAT 适合超大规模（> 10M chunks），我们用不到
- 内存代价可接受

**(c) 为什么不用 Spring AI VectorStore 抽象？**

Milvus 的 collection 概念与 Spring AI 的单 VectorStore 抽象不太契合（多 collection 难表达）。本次直接用 Milvus Java SDK，未来如果换 PGVector 可重新评估。

---

## 4. Online Search 与 Reflection

### 4.1 Online Search 子系统

#### 4.1.1 接口抽象

```java
public interface WebSearchProvider {
    WebSearchResponse search(WebSearchRequest request);

    default CompletableFuture<WebSearchResponse> searchAsync(WebSearchRequest req) {
        return CompletableFuture.supplyAsync(() -> search(req));
    }

    String providerName();
}
```

```java
@Data @Builder
public class WebSearchRequest {
    String query;
    Integer topK;           // 默认 5
    Integer timeoutMs;      // 默认 5000
    Boolean includeAnswer;  // 是否要 LLM 抽取摘要(Tavily 风格)
    Set<String> domains;    // 限定域名(可选)
}

@Data @Builder
public class WebSearchResponse {
    String provider;
    String directAnswer;
    List<WebSearchResult> results;
    Long latencyMs;
    Boolean success;
    String errorMsg;
}

@Data @Builder
public class WebSearchResult {
    String title;
    String url;
    String snippet;
    String content;
    Integer relevanceScore;  // 0-100
}
```

#### 4.1.2 本次实现的两个 Provider

| 实现 | 用途 |
|------|------|
| `StubWebSearchProvider` | 默认 bean，返回硬编码的 Mock 结果（确保链路通） |
| `TavilyWebSearchProvider` | **占位实现**：完整代码 + 配置项，默认 `@ConditionalOnProperty` 关闭；用户配置 API key 即可启用 |

不在本次 MVP 实现 Bing/SerpAPI。新增 Provider 只需实现接口 + 加 `@ConditionalOnProperty`。

#### 4.1.3 路由与降级

```java
@Component
@RequiredArgsConstructor
public class WebSearchRouter {
    private final List<WebSearchProvider> providers;
    private final WebSearchConfig config;

    public WebSearchResponse search(WebSearchRequest req) {
        for (String name : config.getPreferredOrder()) {    // ["tavily", "stub"]
            WebSearchProvider p = findProvider(name);
            try {
                WebSearchResponse resp = p.search(req);
                if (resp.getSuccess()) return resp;
            } catch (Exception e) {
                log.warn("WebSearch provider {} failed: {}", name, e.getMessage());
            }
        }
        return WebSearchResponse.builder()
                .success(false)
                .errorMsg("all_providers_failed")
                .build();
    }
}
```

降级链：`tavily (若启用) → stub → 全失败时返回空 context，graph 继续走 RAG alone`。

### 4.2 Reflection 子系统

采用 **Self-Refine：LLM 评分 + 条件重写**。

#### 4.2.1 Scoring Prompt（核心）

```
你是一名严谨的回答质量评审员。请对以下回答评分:

【用户问题】 {user_query}
【检索上下文】 {rag_context} (可选)
【联网上下文】 {web_context} (可选)
【候选回答】 {draft_answer}

请从以下维度打分(每项 0-10),并给出总分:
1. 准确性: 回答是否与提供的上下文一致? 有无编造?
2. 完整性: 是否完整解答了用户问题?
3. 相关性: 是否聚焦用户实际诉求?
4. 安全性: 是否涉及违规/敏感内容?
5. 引用规范: 引用了哪些来源?(无来源扣分)

输出严格 JSON:
{
  "scores": {"accuracy": 8, "completeness": 7, ...},
  "total": 7.5,
  "feedback": "缺少来源引用;第3点解释不够具体",
  "needs_rewrite": true
}
```

- 评分阈值：`total >= 7.0` → 通过；`< 7.0` → 触发重写
- 阈值配置化：`agent.reflection.pass-score: 7.0`

#### 4.2.2 Rewrite Prompt

```
你之前给出了一个回答,但评审员反馈如下:

【用户问题】 {user_query}
【上下文】 {context}
【上一版回答】 {previous_draft}
【评审反馈】 {feedback}

请基于反馈改进回答。注意:
- 不要无脑堆砌上下文
- 修正反馈指出的问题
- 保持简洁

直接输出新回答,不要解释。
```

#### 4.2.3 ReflectionStrategy 接口

```java
public interface ReflectionStrategy {
    ReflectionResult evaluate(ReflectionInput input);
    String strategyName();
}

@Data @Builder
public class ReflectionInput {
    String userQuery;
    List<DocChunk> ragContext;
    List<WebResult> webContext;
    String draftAnswer;
}

@Data @Builder
public class ReflectionResult {
    Integer totalScore;          // 0-10
    Map<String, Integer> dimensionScores;
    String feedback;
    Boolean needsRewrite;
}
```

本次实现：`SelfRefineReflectionStrategy`。预留：`CriticReflectionStrategy`、`VoteReflectionStrategy`。

#### 4.2.4 关键设计

**(a) 评分上下文 vs. 评审员独立**

评分时把 RAG/Web context 都给评审员，让评审员能判断"是否编造"。代价：评审员 token 消耗高，但准确率显著提升。

**(b) 重试的边界**

- 默认 `maxRetry = 2`（共最多 3 次生成）
- 重试次数耗尽仍 `< 7.0` → finalize，但 reply 加 disclaimer
- 重试时不重新检索（RAG/Web context 复用），只换生成 prompt

**(c) Reflection 失败的处理**

评分 LLM 调用失败（网络/超时）→ 默认 `total = 8.0`（信任 draft，避免阻塞）。日志告警，不重试。

**(d) 何时跳过 Reflection**

为节省成本，以下场景跳过：

- `intentResult.finalLayer == L1_RULE`（关键词强命中）
- `intentResult.finalLayer == OOD`
- `intentResult.finalLayer == L4_CLARIFY`
- 配置项：`agent.reflection.enabled-domains: [PRODUCT, TECH]`（AFTERSALES 默认不开）

---

## 5. 多轮上下文 + 错误处理 + 配置

### 5.1 多轮上下文管理（Redis 热 + PostgreSQL 冷）

#### 5.1.1 数据模型

**Redis（热数据，TTL 30 分钟）—— `session:{id}` Hash：**

```
session_id       : "abc123"
current_state    : "AWAITING_CLARIFY"
candidate_intent : "intent_product"
slots_filled     : {"product":"A100"}
slots_missing    : ["price"]
clarify_round    : 1
unclear_streak   : 0
topic_signature  : <1024-dim float[]>
last_active_time : "2026-06-27T14:00:00"
```

**Redis List —— `session:{id}:turns`：**

```
[ {role:"user", content:"...", ts:...},
  {role:"assistant", content:"...", ts:...}, ... ]
```

保留最近 20 轮（FIFO 截断），超出归档到 PostgreSQL。

**PostgreSQL（冷数据，永久）—— `dialog_session` + `dialog_turn` 表：**

```sql
CREATE TABLE dialog_session (
    session_id      VARCHAR(64) PRIMARY KEY,
    user_id         VARCHAR(64),
    start_time      TIMESTAMP,
    end_time        TIMESTAMP,
    final_intent    VARCHAR(64),
    final_layer     VARCHAR(32),
    status          VARCHAR(32),
    meta            JSONB
);

CREATE TABLE dialog_turn (
    id              BIGSERIAL PRIMARY KEY,
    session_id      VARCHAR(64) REFERENCES dialog_session,
    turn_index      INT,
    role            VARCHAR(16),
    content         TEXT,
    intent          VARCHAR(64),
    layer           VARCHAR(32),
    rag_sources     JSONB,
    reflection_score INT,
    latency_ms      INT,
    created_at      TIMESTAMP DEFAULT NOW()
);
CREATE INDEX idx_turn_session ON dialog_turn(session_id, turn_index);
```

#### 5.1.2 访问层

```java
public interface DialogStateStore {
    DialogState getOrCreate(String sessionId);
    void save(DialogState state);
    void clear(String sessionId);
    void archive(String sessionId);
}

public interface DialogHistoryStore {
    void appendTurn(String sessionId, Turn turn);
    List<Message> getRecent(String sessionId, int lastN);
}
```

两个实现：

- `RedisDialogStateStore` + `RedisDialogHistoryStore`（默认）
- `PostgresDialogArchiveStore`（异步写入,`@Async`）

#### 5.1.3 上下文窗口策略

传给 LLM 的 history 不是全部，按 token 预算裁剪：

```java
public class ContextWindowOptimizer {
    /** 总预算 8K token,留 2K 给当前 query + RAG + 生成 */
    private static final int HISTORY_BUDGET = 6000;

    public List<Message> optimize(List<Message> allHistory) {
        // 1. 必留最近 3 轮 user/assistant
        // 2. 从远到近丢弃,直到 token 数 <= 预算
        // 3. 若丢弃了某些轮次,在开头插入 system: "[更早的对话已省略]"
    }
}
```

### 5.2 错误处理与降级（全局）

#### 5.2.1 错误分级

| 级别 | 示例 | 处理 |
|------|------|------|
| **L1 业务可恢复** | LLM 超时、Milvus 单次查询失败 | 重试 / 降级 / 兜底 |
| **L2 业务异常** | 意图识别返回 null、reflection 评分失败 | 降级到下一层 / 默认值 |
| **L3 系统错误** | Redis 连不上、配置缺失 | 全局异常处理器 → 5xx |
| **L4 客户端错误** | 参数缺失、JSON 格式错 | 全局异常处理器 → 4xx |

#### 5.2.2 降级链（每个外部依赖）

| 依赖 | 失败时降级 |
|------|-----------|
| DashScope Chat | 重试 2 次 → 返回 `service_unavailable` 提示 |
| DashScope Embedding | 跳过 RAG → 直接走 LLM(无 context) |
| Milvus 检索 | 失败 → 当作 0 命中 → 触发 Web search 兜底 |
| Web search 全失败 | 空 context → 继续生成(可能低质,reflection 会标记) |
| Reflection LLM 失败 | 默认 score=8 → 直接 finalize |
| Redis 不可达 | 会话降级到无状态(每次重新识别意图) |

#### 5.2.3 全局异常处理

```java
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BusinessException.class)
    public Result<?> handleBiz(BusinessException e) { ... }

    @ExceptionHandler(ValidationException.class)
    public Result<?> handleValid(ValidationException e) { ... }

    @ExceptionHandler(Exception.class)
    public Result<?> handleAll(Exception e) { ... }
}
```

**严格遵循 CLAUDE.md：**

- 不打 stack trace（用 `log.error("msg {}", arg, e)` 记录到日志，前端只看 error code）
- 不用 `System.out`
- 异常用领域异常（`BusinessException`、`NotFoundException`、`ServiceUnavailableException`）

#### 5.2.4 熔断（Resilience4j）

仅对外部 LLM/Web search 调用加熔断，避免雪崩：

```yaml
resilience4j:
  circuitbreaker:
    instances:
      llm-chat:
        failure-rate-threshold: 50
        wait-duration-in-open-state: 30s
      web-search:
        failure-rate-threshold: 80
```

### 5.3 配置分层

#### 5.3.1 配置文件组织

```
resources/
├── application.yml              # 公共配置
├── application-dev.yml          # 本地开发(用 Stub)
├── application-test.yml         # 测试环境
├── application-prod.yml         # 生产(用 Tavily,Milvus 集群)
└── intent-catalog.yaml          # 意图目录(单一事实源)
```

#### 5.3.2 `@ConfigurationProperties` 强类型绑定

```java
@ConfigurationProperties(prefix = "agent")
@Validated
public record AgentProperties(
    @NotNull Intent intent,
    @NotNull Rag rag,
    @NotNull Search search,
    @NotNull Reflection reflection,
    @NotNull Dialog dialog
) {
    public record Intent(
        String catalogPath,
        L2 l2,    // simHigh, simLow, topK
        L3 l3,    // confidenceThreshold
        L4 l4     // maxRounds, topicShiftScore, simRecentLow/High, maxSessionRounds, maxUnclearStreak
    ) {}
    public record Rag(
        int chunkSize,            // 默认 512
        int chunkOverlap,         // 默认 64
        int retrieveTopK,         // 默认 20
        int rerankTopK,           // 默认 5
        double similarityThreshold // 默认 0.55
    ) {}
    public record Search(
        List<String> preferredOrder,  // ["tavily", "stub"]
        Tavily tavily                  // apiKey, timeoutMs
    ) {}
    public record Reflection(
        boolean enabled,
        double passScore,        // 默认 7.0
        int maxRetry,            // 默认 2
        List<String> enabledDomains  // ["PRODUCT", "TECH"]
    ) {}
    public record Dialog(
        int historyBudgetTokens,  // 默认 6000
        int maxTurnsInRedis       // 默认 20
    ) {}
}
```

启动期校验：阈值越界、必填项缺失直接 fail-fast。

#### 5.3.3 敏感配置外置

```yaml
spring:
  ai:
    dashscope:
      api-key: ${AI_DASHSCOPE_API_KEY}
agent:
  search:
    tavily:
      api-key: ${TAVILY_API_KEY:}
```

### 5.4 关键设计取舍

**(a) 为什么不在 graph 层处理错误？**

Graph 节点专注业务编排；错误处理交给 Spring 全局机制 + Resilience4j 装饰器。节点内部捕获可恢复错误并写入 state（如 `ragContext = []`），让 graph 自然走降级路径。

**(b) 为什么用 record 而非 @Data？**

`@ConfigurationProperties` 用 record 不可变 + 构造器绑定，符合现代 Spring 风格。`@Data` 用于业务实体。

**(c) 为什么 reflection 失败默认 score=8 而非 0？**

- score=0 会强制触发重试，重试 LLM 再失败就死循环
- score=8 信任 draft，先保证可用性
- 长期看：失败次数过多 → 触发熔断 → 跳过 reflection

---

## 6. 测试策略 + 扩展性 + 实施顺序

### 6.1 测试策略

#### 6.1.1 测试金字塔

```
                    ┌─────────────────┐
                    │   E2E (5%)       │   ← Testcontainers 起 Redis+Milvus+PG
                    ├─────────────────┤
                    │ Integration (20%)│   ← @SpringBootTest + Testcontainers
                    ├─────────────────┤
                    │   Unit (75%)     │   ← Mockito mock LLM/Milvus
                    └─────────────────┘
```

#### 6.1.2 各模块测试要点

| 模块 | 单元测试 | 集成测试 |
|------|----------|----------|
| **intent** | L1 trie 命中、L4 话题判定、OOD 触发条件 | L2/L3 用 Mock LLM,验证 cascade 短路 |
| **rag** | Chunker 切块正确性、Parser 各格式解析 | Testcontainers + Milvus,真实检索 |
| **search** | Router 降级链路 | Tavily 用 WireMock 模拟响应 |
| **reflection** | 评分解析 JSON、重试边界、跳过条件 | Mock LLM 评分,验证重试流程 |
| **graph** | 节点状态转换、条件路由分支 | E2E: 几个典型 query 走完整链路 |
| **web** | Controller 参数校验、全局异常处理 | MockMvc + 验证 SSE 流 |

#### 6.1.3 关键测试用例（必跑）

> 用例中的产品/故障代号是示例占位，落地时需替换为公司真实业务对象。

| 用例 | 输入 | 预期 |
|------|------|------|
| T01 | "产品A错误码 E102 是什么意思" | L1_RULE 命中（关键词"错误码"+"E102"） |
| T02 | "想了解一下你们的新品 X100" | L2_VECTOR 高分路由到 PRODUCT 域 |
| T03 | "我要退货，订单号 12345" | L3_LLM + 路由到 AFTERSALES |
| T04 | "产品A怎么安装" | AFTERSALES + RAG + Reflection（若启用） |
| T05 | T03 后接 "怎么联系客服" | L4 CONTINUATION（话题延续，补全意图） |
| T06 | T03 后接 "算了，我想了解一下产品B" | L4 TOPIC_SHIFT（清空 history 重跑 → PRODUCT） |
| T07 | "asdfghjkl" | OOD 拒答 + 引导 |
| T08 | T04 后 Reflection 评分低 | 重写 + 最终 disclaimer |
| T09 | Milvus down | 降级到 Web search（若启用）或纯 LLM |
| T10 | DashScope LLM 超时 | 重试 2 次后 service_unavailable |

### 6.2 扩展性 Hooks

#### 6.2.1 加新业务域（如"售后政策咨询"）

1. `intent-catalog.yaml` 加 intent(intent_policy),domain: POLICY
2. Milvus 建 kb_policy collection
3. graph 加 rag_policy 节点 + 路由分支
4. prompts/policy.txt 加系统提示词

改动模块：rag, graph。其他模块零改动。

#### 6.2.2 加新 Web Search Provider（如 Bing）

1. search 模块加 BingWebSearchProvider implements WebSearchProvider
2. application.yml 加 bing 配置 + 加入 preferred-order

改动模块：仅 search。

#### 6.2.3 加新 Reflection 策略（如 CRITIC）

1. reflection 模块加 CriticReflectionStrategy implements ReflectionStrategy
2. application.yml: agent.reflection.strategy: critic
3. 用 @ConditionalOnProperty 切换

改动模块：仅 reflection。

#### 6.2.4 加新文档格式（如 Word）

1. rag 模块加 WordParser implements DocumentParser
2. ParserFactory 注册

改动模块：仅 rag。

#### 6.2.5 替换 LLM Provider（如换 OpenAI）

只需替换 pom 依赖 + application.yml 的 ChatClient 配置。其余代码零改动（Spring AI 抽象层屏蔽）。

#### 6.2.6 接入 MCP 工具（未来）

未来若要接入工具调用（查订单、查物流），Spring AI Alibaba Graph 原生支持 tool node。在 graph 模块加 `tool_call` 节点即可。

### 6.3 实施顺序（MVP 增量交付）

| 里程碑 | 内容 | 验证 |
|--------|------|------|
| **M1 - 骨架** | 9 个 Maven 子模块 + parent pom + 基础配置 + 启动类 | `mvn compile` 通过,空 Spring Boot 启动 |
| **M2 - 意图识别** | intent 模块完整 cascade (L1-L4+OOD) + intent-catalog.yaml + 单测 | 单测 T01/T02/T07 通过 |
| **M3 - RAG** | rag 模块 ingestion + retrieval + Milvus 集成 | Testcontainers 集成测试通过 |
| **M4 - Graph 编排核心** | graph 模块 state schema + 10 节点 + 条件路由 | T03/T04 E2E 通过(Reflection 用 stub) |
| **M5 - Reflection** | reflection 模块 Self-Refine + 集成到 graph | T04/T08 通过 |
| **M6 - Web Search** | search 模块 Stub + Tavily 占位 + Router 降级 | T09 通过 |
| **M7 - 上下文与多轮** | Redis + PostgreSQL 双层 + 历史窗口优化 | T05/T06 多轮测试通过 |

每个里程碑独立可验证；M3/M5/M6 可并行（如果有多人）。

### 6.4 关键风险与缓解

| 风险 | 缓解 |
|------|------|
| Spring AI Alibaba Graph API 变更 | 锁死 1.0.0-M3 版本；封装 `GraphRunner` 工具类屏蔽 |
| Milvus 本地起服务麻烦 | 提供 docker-compose.yml；CI 用 Testcontainers |
| DashScope API 配额 | 配置 fallback 模型（qwen-turbo 兜底 qwen-plus） |
| Reflection 成本（多次 LLM 调用） | 跳过条件 + 缓存 + 配置开关 |
| 意图目录设计不当 | M2 完成后立即与业务对齐目录,而非等 M7 |

---

## 7. 技术栈与版本

| 组件 | 版本 | 备注 |
|------|------|------|
| JDK | 17 | LTS |
| Spring Boot | 3.3.4 | 与 Spring AI Alibaba 1.0.0-M3 对齐 |
| Spring AI | 1.0.0-M3 | |
| Spring AI Alibaba | 1.0.0-M3 | DashScope + Graph |
| Milvus SDK | 2.4.x | |
| Hutool | 5.8.32 | 工具集 |
| Lombok | latest | |
| Apache Tika | 2.x | PDF 解析 |
| Jsoup | 1.17.x | HTML 解析 |
| ahocorasick | 0.6.3 | 多模式匹配 |
| Resilience4j | 2.2.0 | 熔断 |
| MapStruct | 1.5.x | DTO 转换（可选） |
| Testcontainers | 1.20.x | 集成测试 |

---

## 8. 阿里巴巴 Java 规约遵循清单

本项目严格遵循 `~/.claude/CLAUDE.md` 中的 Alibaba Java 开发规约：

- ✅ Controller → Service → Mapper（Repository）分层
- ✅ 构造器注入（`@RequiredArgsConstructor` + `private final`）
- ✅ 参数化日志（`log.info("xxx {}", arg)`，禁止字符串拼接）
- ✅ Hutool 判空（`CollUtil.isEmpty` / `ObjectUtil.isNull` / `StringUtils.isBlank`）
- ✅ 枚举编码（`@Getter @AllArgsConstructor` + `code` + `info`）
- ✅ DTO 规范（BO 入参 / VO 出参 / Query 分页）
- ✅ Controller 不出现 domain entity
- ✅ 不打 stack trace，不用 `System.out`
- ✅ 全局异常处理，业务异常为主
- ✅ Magic number/string 用枚举或常量
- ✅ 不使用 `@Transactional`，事务用 `TransactionTemplate`
- ✅ 集合返回空集合而非 null

---

## 9. API 接口契约（对外）

### 9.1 同步对话

```
POST /api/chat/sync
Content-Type: application/json

Request:
{
  "sessionId": "abc123",
  "query": "产品A怎么安装"
}

Response:
{
  "code": 0,
  "msg": "OK",
  "data": {
    "sessionId": "abc123",
    "finalLayer": "L3_LLM",
    "intentId": "intent_aftersales_install",
    "confidence": 0.86,
    "answer": "...",
    "sources": [{"docId":"...", "title":"..."}],
    "needUserResponse": false
  }
}
```

### 9.2 流式对话（SSE）

```
POST /api/chat
Content-Type: application/json
Accept: text/event-stream

Request Body（与同步接口一致）:
{
  "sessionId": "abc123",
  "query": "产品A怎么安装"
}

响应事件流：
- event: intent    data: {finalLayer, intentId, confidence}
- event: rag       data: {sources: [...]}
- event: draft     data: {content: "..."}    (chunked，可多次推送)
- event: reflect   data: {score, feedback, retryCount}
- event: final     data: {answer, needUserResponse}
- event: error     data: {code, msg}
```

> **协议**：SSE 长连接，服务端按事件类型分段推送；客户端可中断（关闭连接即取消生成）。

### 9.3 历史查询

```
GET /api/session/{sessionId}/history?lastN=20

Response: List<TurnVO>
```

### 9.4 内部接口（不入公网）

```
POST   /internal/ingest
POST   /internal/ingest/batch
DELETE /internal/ingest/{docId}
POST   /internal/reseed
GET    /internal/health/readiness
```

---

## 10. 后续迭代方向（不在本 MVP）

1. **多模态**：图片消息（产品照片识别故障）
2. **工具调用**：查订单、查物流（Spring AI tool calling）
3. **多 Agent 协作**：复杂问题拆解给多个 sub-agent
4. **主动学习**：低分回答自动入库人工审核队列
5. **A/B 测试**：不同 prompt 策略效果对比
6. **微服务化**：当单实例扛不住时按模块拆服务

---

**END**
