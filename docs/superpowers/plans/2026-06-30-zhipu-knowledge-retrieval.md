# Zhipu 知识库检索接入 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 RAG 节点新增 `ZhipuKnowledgeRetriever`,通过 `agent.rag.retriever=zhipu` 激活,调智谱 `/retrieve` API 拿文档片段映射成 `DocChunk`。

**Architecture:** 与现有 `MilvusVectorRetriever` 平级,各自 `@ConditionalOnProperty` 激活,互斥切换。用 Spring `RestClient`(项目约定)。`parseResponse` / `mapToDocChunk` 抽成 package-private 方法便于单测。`retrieve` 永不抛异常 —— 任何失败返回空列表,`RagNode` 自然走"无资料"路径。

**Tech Stack:** Spring Boot 3.5 `RestClient`,Spring AI 1.1.2 `VectorRetrievalService` SPI,Jackson,Hutool `StrUtil`/`CollUtil`,JUnit 5。

**Spec:** `docs/superpowers/specs/2026-06-30-zhipu-knowledge-retrieval-design.md`

---

## File Structure

**New files:**
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/ZhipuKnowledgeProperties.java` — `@ConfigurationProperties(prefix="agent.rag.zhipu")` POJO
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java` — `VectorRetrievalService` impl, gated by `agent.rag.retriever=zhipu`
- `support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java` — unit tests for parse/map + empty-knowledge-ids path

**Modified files:**
- `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/RagAutoConfiguration.java` — add `@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)`
- `support-copilot-web/src/main/resources/application.yml` — add `agent.rag.retriever` + `agent.rag.zhipu` block

---

## Task 1: ZhipuKnowledgeProperties config POJO

**Files:**
- Create: `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/ZhipuKnowledgeProperties.java`

- [ ] **Step 1: Create the properties class**

```java
package com.hmoob.supportcopilot.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 智谱知识库检索配置。绑定前缀 agent.rag.zhipu。
 *
 * <p>用 @ConfigurationProperties 而非 flat @Value,因为 knowledgeIds 是 List。
 * 默认值参考智谱 API 文档常见用法,业务方按需覆盖。</p>
 */
@Data
@ConfigurationProperties(prefix = "agent.rag.zhipu")
public class ZhipuKnowledgeProperties {

    /** 智谱 API key(必填,空时 retriever 内部返回空列表) */
    private String apiKey;
    /** API 基础地址 */
    private String baseUrl = "https://open.bigmodel.cn/api/paas/v4";
    /** 知识库 ID 列表(flat,不区分 domain) */
    private List<String> knowledgeIds = new ArrayList<>();
    /** 召回 top_k */
    private int topK = 5;
    /** 返回 top_n */
    private int topN = 5;
    /** 召回方法:0=混合,1=向量,2=关键词 */
    private int recallMethod = 0;
    /** 向量召回占比(0.0~1.0) */
    private double recallRatio = 0.5;
    /** 是否 rerank */
    private boolean rerankStatus = false;
}
```

- [ ] **Step 2: Verify compile**

Run: `mvn -pl support-copilot-rag -am compile -q`
Expected: no output (success)

- [ ] **Step 3: Commit**

```bash
git add support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/ZhipuKnowledgeProperties.java
git commit -m "feat(rag): add ZhipuKnowledgeProperties config POJO"
```

---

## Task 2: Register properties + wire ZhipuKnowledgeRetriever skeleton (no HTTP yet)

**Files:**
- Modify: `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/RagAutoConfiguration.java`
- Create: `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java`
- Test: `support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java`

- [ ] **Step 1: Update RagAutoConfiguration to enable properties**

Replace `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/RagAutoConfiguration.java` with:

```java
package com.hmoob.supportcopilot.rag.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

@AutoConfiguration
@ComponentScan(basePackages = "com.hmoob.supportcopilot.rag")
@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)
public class RagAutoConfiguration {
}
```

- [ ] **Step 2: Write the failing test** at `support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java`:

```java
package com.hmoob.supportcopilot.rag.retrieval;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.config.ZhipuKnowledgeProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ZhipuKnowledgeRetrieverTest {

    @Test
    void retrieve_emptyKnowledgeIds_returnsEmptyWithoutHttp() {
        ZhipuKnowledgeProperties props = new ZhipuKnowledgeProperties();
        props.setKnowledgeIds(java.util.Collections.emptyList());
        ZhipuKnowledgeRetriever retriever = new ZhipuKnowledgeRetriever(props);

        List<com.hmoob.supportcopilot.domain.entity.DocChunk> result =
                retriever.retrieve("怎么退货", BusinessDomainEnum.AFTERSALES, 5);

        assertTrue(result.isEmpty());
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `mvn -pl support-copilot-rag test -Dtest=ZhipuKnowledgeRetrieverTest`
Expected: FAIL (compilation error — `ZhipuKnowledgeRetriever` does not exist)

- [ ] **Step 4: Implement ZhipuKnowledgeRetriever skeleton** at `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java`:

```java
package com.hmoob.supportcopilot.rag.retrieval;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.config.ZhipuKnowledgeProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * 智谱知识库检索实现。激活方式:agent.rag.retriever=zhipu。
 *
 * <p>调智谱 /retrieve API,把返回的文档片段映射成 DocChunk。
 * 与 MilvusVectorRetriever 互斥(用不同 conditional property 激活)。</p>
 *
 * <p>domain 参数接受但忽略 —— 智谱按 knowledge_ids 检索,不按业务域。
 * 永远不抛异常,失败返回空列表,RagNode 自然走"无资料"路径。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.rag", name = "retriever", havingValue = "zhipu")
public class ZhipuKnowledgeRetriever implements VectorRetrievalService {

    private static final int MAX_QUERY_LENGTH = 1000;

    private final ZhipuKnowledgeProperties props;
    private final RestClient restClient;

    public ZhipuKnowledgeRetriever(ZhipuKnowledgeProperties props) {
        this.props = props;
        this.restClient = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public List<DocChunk> retrieve(String query, BusinessDomainEnum domain, int topK) {
        log.info("ZhipuKnowledgeRetriever retrieve, query={}, domain={} (ignored), topK={}",
                query, domain, topK);

        if (CollUtil.isEmpty(props.getKnowledgeIds())) {
            log.warn("Zhipu knowledge-ids empty, returning empty list");
            return List.of();
        }
        if (StrUtil.isBlank(props.getApiKey())) {
            log.warn("Zhipu api-key empty, returning empty list");
            return List.of();
        }

        String truncatedQuery = query.length() > MAX_QUERY_LENGTH
                ? query.substring(0, MAX_QUERY_LENGTH) : query;

        // TODO Task 3: build body, call /retrieve, parse response
        return new ArrayList<>();
    }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `mvn -pl support-copilot-rag test -Dtest=ZhipuKnowledgeRetrieverTest`
Expected: PASS, `Tests run: 1, Failures: 0`

- [ ] **Step 6: Commit**

```bash
git add support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/config/RagAutoConfiguration.java \
        support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java \
        support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java
git commit -m "feat(rag): add ZhipuKnowledgeRetriever skeleton with empty-list guards"
```

---

## Task 3: Response parsing + chunk mapping (pure logic)

**Files:**
- Modify: `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java`
- Test: `support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java`

- [ ] **Step 1: Add parsing tests** — append to `ZhipuKnowledgeRetrieverTest.java`:

```java
    @Test
    void parseResponse_validJson_mapsAllFields() throws Exception {
        ZhipuKnowledgeProperties props = new ZhipuKnowledgeProperties();
        ZhipuKnowledgeRetriever retriever = new ZhipuKnowledgeRetriever(props);

        String json = "{\"code\":200,\"message\":\"ok\",\"data\":[" +
                "{\"text\":\"7天无理由退货\",\"score\":0.95," +
                "\"metadata\":{\"knowledge_id\":\"kb123\",\"doc_name\":\"退货政策.pdf\",\"_id\":\"seg_1\"}}," +
                "{\"text\":\"联系客服\",\"score\":0.82," +
                "\"metadata\":{\"knowledge_id\":\"kb123\",\"doc_name\":\"退货政策.pdf\",\"_id\":\"seg_2\"}}" +
                "]}";

        List<com.hmoob.supportcopilot.domain.entity.DocChunk> chunks = retriever.parseResponse(json);

        org.junit.jupiter.api.Assertions.assertEquals(2, chunks.size());

        com.hmoob.supportcopilot.domain.entity.DocChunk first = chunks.get(0);
        org.junit.jupiter.api.Assertions.assertEquals("7天无理由退货", first.getContent());
        org.junit.jupiter.api.Assertions.assertEquals(0.95, first.getSimilarity());
        org.junit.jupiter.api.Assertions.assertEquals("seg_1", first.getId());
        org.junit.jupiter.api.Assertions.assertEquals("kb123", first.getMetadata().getDocId());
        org.junit.jupiter.api.Assertions.assertEquals("退货政策.pdf", first.getMetadata().getSourcePath());
        org.junit.jupiter.api.Assertions.assertEquals("退货政策.pdf", first.getMetadata().getTitleH1());
    }

    @Test
    void parseResponse_invalidJson_returnsEmpty() {
        ZhipuKnowledgeProperties props = new ZhipuKnowledgeProperties();
        ZhipuKnowledgeRetriever retriever = new ZhipuKnowledgeRetriever(props);

        List<com.hmoob.supportcopilot.domain.entity.DocChunk> chunks = retriever.parseResponse("not json at all");

        assertTrue(chunks.isEmpty());
    }

    @Test
    void parseResponse_emptyData_returnsEmpty() {
        ZhipuKnowledgeProperties props = new ZhipuKnowledgeProperties();
        ZhipuKnowledgeRetriever retriever = new ZhipuKnowledgeRetriever(props);

        List<com.hmoob.supportcopilot.domain.entity.DocChunk> chunks =
                retriever.parseResponse("{\"code\":200,\"data\":[]}");

        assertTrue(chunks.isEmpty());
    }

    @Test
    void parseResponse_nullMetadata_doesNotThrow() {
        ZhipuKnowledgeProperties props = new ZhipuKnowledgeProperties();
        ZhipuKnowledgeRetriever retriever = new ZhipuKnowledgeRetriever(props);

        String json = "{\"data\":[{\"text\":\"片段\",\"score\":0.5,\"metadata\":null}]}";

        List<com.hmoob.supportcopilot.domain.entity.DocChunk> chunks = retriever.parseResponse(json);

        org.junit.jupiter.api.Assertions.assertEquals(1, chunks.size());
        org.junit.jupiter.api.Assertions.assertEquals("片段", chunks.get(0).getContent());
        org.junit.jupiter.api.Assertions.assertEquals("", chunks.get(0).getMetadata().getDocId());
    }
```

Also add this import at the top of the test file:
```java
import static org.junit.jupiter.api.Assertions.assertTrue;
```
(Already present from Task 2 — verify.)

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn -pl support-copilot-rag test -Dtest=ZhipuKnowledgeRetrieverTest`
Expected: FAIL (compilation error — `parseResponse` method does not exist)

- [ ] **Step 3: Implement parseResponse and mapToDocChunk** — add these package-private methods to `ZhipuKnowledgeRetriever.java` (before the closing `}`):

```java
    @SuppressWarnings("unchecked")
    java.util.List<DocChunk> parseResponse(String json) {
        try {
            com.fasterxml.jackson.databind.JsonNode root =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            com.fasterxml.jackson.databind.JsonNode dataArray = root.path("data");
            if (!dataArray.isArray()) {
                log.warn("Zhipu response has no data array, returning empty");
                return java.util.List.of();
            }
            java.util.List<DocChunk> chunks = new java.util.ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode item : dataArray) {
                chunks.add(mapToDocChunk(item));
            }
            return chunks;
        } catch (Exception e) {
            log.warn("Zhipu response parse failed, err={}", e.getMessage());
            return java.util.List.of();
        }
    }

    private DocChunk mapToDocChunk(com.fasterxml.jackson.databind.JsonNode item) {
        DocChunk c = new DocChunk();
        c.setContent(item.path("text").asText(""));
        double score = item.path("score").asDouble(0.0);
        c.setSimilarity(score);

        com.hmoob.supportcopilot.domain.entity.DocMetadata m =
                new com.hmoob.supportcopilot.domain.entity.DocMetadata();
        com.fasterxml.jackson.databind.JsonNode meta = item.path("metadata");
        if (meta != null && !meta.isMissingNode() && !meta.isNull()) {
            c.setId(meta.path("_id").asText(""));
            m.setDocId(meta.path("knowledge_id").asText(""));
            String docName = meta.path("doc_name").asText("");
            m.setSourcePath(docName);
            m.setTitleH1(docName);
        } else {
            c.setId("");
            m.setDocId("");
            m.setSourcePath("");
            m.setTitleH1("");
        }
        c.setMetadata(m);
        return c;
    }
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `mvn -pl support-copilot-rag test -Dtest=ZhipuKnowledgeRetrieverTest`
Expected: PASS, `Tests run: 5, Failures: 0`

- [ ] **Step 5: Commit**

```bash
git add support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java \
        support-copilot-rag/src/test/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetrieverTest.java
git commit -m "feat(rag): add Zhipu response parsing and DocChunk mapping"
```

---

## Task 4: Wire HTTP call into retrieve()

**Files:**
- Modify: `support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java`

- [ ] **Step 1: Replace the TODO stub in `retrieve()` with the real HTTP call**

Find the `// TODO Task 3: build body, call /retrieve, parse response` line (added in Task 2) and replace it (and the `return new ArrayList<>();` line right after) with:

```java
        try {
            java.util.Map<String, Object> body = new java.util.HashMap<>();
            body.put("query", truncatedQuery);
            body.put("knowledge_ids", props.getKnowledgeIds());
            body.put("top_k", props.getTopK());
            body.put("top_n", props.getTopN());
            body.put("recall_method", props.getRecallMethod());
            body.put("recall_ratio", props.getRecallRatio());
            body.put("rerank_status", props.isRerankStatus());

            long start = System.currentTimeMillis();
            org.springframework.http.ResponseEntity<String> resp = restClient.post()
                    .uri("/retrieve")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + props.getApiKey())
                    .body(body)
                    .retrieve()
                    .toEntity(String.class);
            long cost = System.currentTimeMillis() - start;
            log.info("Zhipu /retrieve ok, status={}, latencyMs={}", resp.getStatusCode().value(), cost);

            if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) {
                log.warn("Zhipu /retrieve failed, status={}", resp.getStatusCode().value());
                return List.of();
            }
            return parseResponse(resp.getBody());
        } catch (Exception e) {
            log.warn("Zhipu /retrieve exception, query={}, err={}", truncatedQuery, e.getMessage());
            return List.of();
        }
```

- [ ] **Step 2: Verify compile + all existing tests still pass**

Run: `mvn -pl support-copilot-rag test`
Expected: BUILD SUCCESS, all rag-module tests pass (including the 5 from Task 3; the empty-knowledge-ids test still doesn't hit HTTP, the parse tests are pure logic)

- [ ] **Step 3: Commit**

```bash
git add support-copilot-rag/src/main/java/com/hmoob/supportcopilot/rag/retrieval/ZhipuKnowledgeRetriever.java
git commit -m "feat(rag): wire Zhipu /retrieve HTTP call into retrieve()"
```

---

## Task 5: application.yml config + final verification

**Files:**
- Modify: `support-copilot-web/src/main/resources/application.yml`

- [ ] **Step 1: Add retriever switch + zhipu block under agent.rag**

Read the current `agent.rag` block. It currently looks like:
```yaml
  rag:
    chunk-size: 512
    chunk-overlap: 64
    retrieve-top-k: 20
    rerank-top-k: 5
    similarity-threshold: 0.55
```

Add `retriever` switch and `zhipu` sub-block AFTER `similarity-threshold`:
```yaml
  rag:
    chunk-size: 512
    chunk-overlap: 64
    retrieve-top-k: 20
    rerank-top-k: 5
    similarity-threshold: 0.55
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

Indentation: 4 spaces for keys under `rag:` (2 for `agent:`, 2 for `rag:`).

- [ ] **Step 2: Full clean test**

Run: `mvn clean test`
Expected: BUILD SUCCESS, all modules green. Total ~95+ tests, 0 failures (5 new Zhipu tests added in Tasks 2 & 3).

- [ ] **Step 3: Commit**

```bash
git add support-copilot-web/src/main/resources/application.yml
git commit -m "feat(config): add agent.rag.retriever switch and zhipu knowledge config"
```

---

## Self-Review Checklist (for the implementer to re-verify)

- [ ] `ZhipuKnowledgeProperties` exists with all 8 fields + correct prefix `agent.rag.zhipu`
- [ ] `RagAutoConfiguration` has `@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)`
- [ ] `ZhipuKnowledgeRetriever` gated by `@ConditionalOnProperty(prefix="agent.rag", name="retriever", havingValue="zhipu")`
- [ ] `retrieve()` handles: empty knowledge-ids, blank api-key, long query (>1000 truncated), HTTP non-2xx, exception → all return empty list
- [ ] `parseResponse` is package-private (no `private`) so tests can call it directly
- [ ] `parseResponse` handles: valid JSON, invalid JSON, empty data array, null metadata field
- [ ] `mapToDocChunk` maps: text→content, score→similarity, metadata._id→id, metadata.knowledge_id→metadata.docId, metadata.doc_name→metadata.sourcePath AND metadata.titleH1
- [ ] `application.yml` has `agent.rag.retriever: zhipu` + full `zhipu:` sub-block
- [ ] Full `mvn clean test` passes with 0 failures
