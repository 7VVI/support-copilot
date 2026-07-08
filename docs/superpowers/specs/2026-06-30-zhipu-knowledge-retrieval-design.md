# Zhipu 知识库检索接入设计

> 日期: 2026-06-30
> 状态: 设计已确认,待写实施计划
> 范围: 为 RAG 节点新增智谱知识库检索能力,与现有 Milvus retriever 平级可切换

## 1. 背景与目标

当前 `RagNode` 通过 `VectorRetrievalService` SPI 检索资料,只有一个实现 `MilvusVectorRetriever`(自托管 Milvus 向量库,gated by `agent.intent.l2.impl=milvus`)。默认无 retriever → 返回空列表。

业务方有智谱知识库(在智谱平台上维护文档),需要让 RAG 节点能直接查智谱知识库,不依赖自建 Milvus。

**目标:** 新增 `ZhipuKnowledgeRetriever implements VectorRetrievalService`,通过配置切换激活,调智谱 `/retrieve` API 拿文档片段,映射成 `DocChunk` 返回。

**非目标:**
- 不改 `VectorRetrievalService` 接口签名
- 不改 `RagNode` 调用方
- 不引入 Redis 缓存(YAGNI,后续可加)
- 不引入 LangChain4j `@Tool`(本项目不用 LangChain4j)
- 不实现 Zhipu + Milvus 并检索合并

## 2. 架构

### 2.1 与 Milvus 平级、互斥切换

```
VectorRetrievalService
├── MilvusVectorRetriever      @ConditionalOnProperty(agent.intent.l2.impl=milvus)
│   (现有,同时承担 L2 intent 角色)
└── ZhipuKnowledgeRetriever    @ConditionalOnProperty(agent.rag.retriever=zhipu)  ← 新增
```

两个实现用**不同的**配置 property 激活,互不干扰。文档约束:**不要同时设 `agent.rag.retriever=zhipu` 和 `agent.intent.l2.impl=milvus`**,否则出现两个 `VectorRetrievalService` bean 导致 `RagNode` 的 `ObjectProvider` 歧义。实际部署二选一。

### 2.2 ZhipuKnowledgeRetriever 内部流程

```
retrieve(query, domain, topK):
  1. domain 参数接受但忽略(日志一行说明 "domain filtering not supported for Zhipu")
  2. knowledgeIds 空 → 直接返回 List.of(),不发 HTTP
  3. query 超过 1000 字 → 截断到 1000 字(防止超 API 限制,参考实现的做法)
  4. POST {baseUrl}/retrieve
       body: {query, knowledge_ids, top_k, top_n, recall_method, recall_ratio, rerank_status}
       header: Authorization: Bearer {apiKey}, Content-Type: application/json
  5. 非 200 → log warn + 返回空列表
  6. 解析 {code, message, data: [{text, score, metadata: {knowledge_id, doc_name, _id}}]}
  7. 映射成 List<DocChunk>
  8. 任何异常(网络/解析) → log warn + 返回空列表(不抛)
```

**关键:** `retrieve` 永远不抛异常。失败时返回空列表,`RagNode` 自然走"无资料"路径(`GenerateDraftNode` 收到空 RAG context → LLM/system prompt 已指示坦诚说明)。

### 2.3 HTTP 客户端

用 Spring `RestClient`(项目约定,与 `TavilyWebSearchProvider` / `ZhiPuWebSearchProvider` 一致)。**不引 OkHttp**(参考实现用了,但本项目无此依赖,统一 RestClient)。

## 3. DocChunk 映射

智谱 API 返回字段 → `DocChunk` / `DocMetadata`:

| 智谱字段 | DocChunk 字段 | 说明 |
|---|---|---|
| `metadata._id` | `id` | 段落唯一 ID |
| `text` | `content` | 段落正文 |
| `score` | `similarity` | 相似度 |
| `metadata.knowledge_id` | `metadata.docId` | 所属知识库 ID |
| `metadata.doc_name` | `metadata.sourcePath` | 文档名 |
| `metadata.doc_name` | `metadata.titleH1` | 文档名(让 `StubDraftStrategy` 显示 `[doc_name] content`) |
| (无) | `metadata.domain` | **不设**(忽略 domain 的体现;`RagNode` 信任 retriever 返回值,不再二次过滤) |
| (无) | `metadata.titleH2`/`titleH3`/`chunkIndex`/`ingestedAt` | 不设 |

`metadata` 整个为 null 时兜底空字符串,不 NPE。

## 4. 配置

### 4.1 ZhipuKnowledgeProperties

```java
@Data
@ConfigurationProperties(prefix = "agent.rag.zhipu")
public class ZhipuKnowledgeProperties {
    private String apiKey;
    private String baseUrl = "https://open.bigmodel.cn/api/paas/v4";
    private List<String> knowledgeIds = new ArrayList<>();
    private int topK = 5;
    private int topN = 5;
    private int recallMethod = 0;
    private double recallRatio = 0.5;
    private boolean rerankStatus = false;
}
```

通过 `@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)` 注册到 `RagAutoConfiguration`。

用 `@ConfigurationProperties` 而非 flat `@Value`,因为 `knowledgeIds` 是 List,且参数较多;与现有 `IntentLayerProperties` 模式一致。

### 4.2 application.yml

`agent.rag` 块下新增 `retriever` 开关 + `zhipu` 子块:

```yaml
agent:
  rag:
    retriever: zhipu        # zhipu | (不设则无 RAG retriever;Milvus 走 agent.intent.l2.impl)
    zhipu:
      api-key: ${ZHIPU_KB_API_KEY:}
      base-url: https://open.bigmodel.cn/api/paas/v4
      knowledge-ids:
        - ${ZHIPU_KB_ID_1:}
      top-k: 5
      top-n: 5
      recall-method: 0
      recall-ratio: 0.5
      rerank-status: false
```

## 5. 异常与降级

| 场景 | 行为 |
|---|---|
| `knowledgeIds` 空 | 返回空列表,不发 HTTP(省钱) |
| `apiKey` 空 | 返回空列表 + log warn(配置错误兜底) |
| query 超 1000 字 | 截断到 1000 字 |
| HTTP 非 200 | log warn(含状态码)+ 返回空列表 |
| 网络/IO 异常 | log warn(含异常消息)+ 返回空列表 |
| 响应非 JSON / 缺 data 字段 | log warn + 返回空列表 |
| 单个 chunk 的 metadata 为 null | 该 chunk 的 metadata 字段兜底空字符串,不 NPE,继续处理其他 chunk |

**永远不抛异常** —— `retrieve` 契约是返回 `List<DocChunk>`,空列表表示"没找到"。`RagNode` 和下游 `GenerateDraftNode` 已经处理空 RAG context 的场景。

## 6. 测试

`ZhipuKnowledgeRetrieverTest`(单元测试,放在 `support-copilot-rag/src/test/.../retrieval/`):

把 `parseResponse(String json)` 和 `mapToDocChunk(Map<String, Object> item)` 抽成 package-private 方法便于单测,与现有 `OodHandler.parseLlmReply` / `L3LlmClassifier.parseResponse` 风格一致。

| 测试 | 验证点 |
|---|---|
| `retrieve_emptyKnowledgeIds_returnsEmpty` | knowledgeIds 空 → 返回空列表,不发 HTTP(用 spy/计数或直接看 log 验证) |
| `parseResponse_validJson_mapsAllFields` | 喂完整 JSON → 验证 DocChunk 的 content/similarity/id/metadata.docId/metadata.titleH1 全部正确 |
| `parseResponse_invalidJson_returnsEmpty` | 喂非 JSON / 缺 data 字段 → 返回空列表,不抛 |
| `parseResponse_emptyData_returnsEmpty` | data 字段为空数组 → 返回空列表 |
| `mapToDocChunk_nullMetadata_doesNotThrow` | item 的 metadata 为 null → 字段兜底空串,不 NPE |

HTTP 层(RestClient 调用链)不写单测 —— 跟现有 Tavily/ZhiPu web search provider 一致(plumbing 太薄,Mock RestClient 链冗长)。`buildRequestBody` 这种纯字符串拼装模式在其他模块已覆盖。

## 7. 影响面

**新建(3 个文件):**
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/ZhipuKnowledgeProperties.java`
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java`
- `support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java`

**修改(2 个文件):**
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/RagAutoConfiguration.java`(加 `@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)`)
- `support-copilot-web/src/main/resources/application.yml`(加 `agent.rag.retriever` + `agent.rag.zhipu` 块)

## 8. 向后兼容

- 默认不激活(`agent.rag.retriever` 不设 → 无 ZhipuKnowledgeRetriever bean,现有行为不变)
- `VectorRetrievalService` 接口、`RagNode` 调用方、`DocChunk` 结构全部不动
- Milvus 路径完全不受影响(自己的 conditional property)
- 现有所有测试不需要改(新 retriever 默认不激活,不影响现有 Spring context)
