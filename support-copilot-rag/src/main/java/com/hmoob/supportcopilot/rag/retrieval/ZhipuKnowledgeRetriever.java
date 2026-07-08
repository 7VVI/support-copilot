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
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * 智谱知识库检索实现。激活方式:agent.rag.retriever=zhipu。
 *
 * <p>调智谱 /retrieve API,把返回的文档片段映射成 DocChunk。
 * 与 MilvusVectorRetriever 互斥(用不同 conditional property 激活)。</p>
 *
 * <p>domain 参数接受但忽略 —— 智谱按 knowledge_ids 检索,不按业务域。
 * 永远不抛异常,失败返回空列表,下游检索节点自然走"无资料"路径。</p>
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
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        this.restClient = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(factory)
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

        try {
            java.util.Map<String, Object> body = new java.util.HashMap<>();
            body.put("query", truncatedQuery);
            body.put("knowledge_ids", props.getKnowledgeIds());
            body.put("top_k", props.getTopK());
            body.put("top_n", props.getTopN());
            body.put("recall_method", props.getRecallMethod());
            body.put("recall_ratio", props.getRecallRatio());
            body.put("rerank_status", props.isRerankStatus() ? 1 : 0);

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
            log.warn("Zhipu /retrieve exception, query={}", truncatedQuery, e);
            return List.of();
        }
    }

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
}
