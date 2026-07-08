package com.hmoob.supportcopilot.rag.retrieval;

import cn.hutool.core.collection.CollUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.l2.L2VectorRetriever;
import com.hmoob.supportcopilot.intent.l2.VectorRetrievalResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Milvus 真实向量检索实现。同时实现 L2VectorRetriever (intent cascade) 和
 * VectorRetrievalService (rag 节点)。
 *
 * 通过 @ConditionalOnProperty(name = "agent.intent.l2.impl", havingValue = "milvus")
 * 在生产环境覆盖 StubVectorRetriever。M3 默认仍是 Stub。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agent.intent.l2", name = "impl", havingValue = "milvus")
public class MilvusVectorRetriever implements VectorRetrievalService, L2VectorRetriever {

    private final VectorStore vectorStore;

    @Value("${agent.intent.l2.sim-high:0.85}")
    private double simHigh;

    @Value("${agent.intent.l2.sim-low:0.55}")
    private double simLow;

    @Override
    public VectorRetrievalResult retrieve(String query) {
        long start = System.currentTimeMillis();

        List<Document> hits = vectorStore.similaritySearch(
                SearchRequest.builder()
                        .query(query)
                        .topK(1)
                        .similarityThreshold(0.0)
                        .build()
        );

        if (CollUtil.isEmpty(hits)) {
            return VectorRetrievalResult.builder()
                    .finalLayer(LayerEnum.L2_VECTOR)
                    .verdict(VectorRetrievalResult.Verdict.LOW)
                    .similarity(0.0)
                    .build();
        }

        Document top = hits.get(0);
        double score = top.getScore() != null ? top.getScore() : 0.0;
        String intentId = inferIntentId(top);

        VectorRetrievalResult.Verdict verdict;
        if (score >= simHigh) verdict = VectorRetrievalResult.Verdict.HIGH;
        else if (score >= simLow) verdict = VectorRetrievalResult.Verdict.MIDDLE;
        else verdict = VectorRetrievalResult.Verdict.LOW;

        long cost = System.currentTimeMillis() - start;
        log.info("L2(milvus) retrieved, query={}, intent={}, score={}, verdict={}, latencyMs={}",
                query, intentId, score, verdict, cost);

        return VectorRetrievalResult.builder()
                .finalLayer(LayerEnum.L2_VECTOR)
                .intentId(intentId)
                .similarity(score)
                .verdict(verdict)
                .build();
    }

    private String inferIntentId(Document doc) {
        Object domainObj = doc.getMetadata().get("domain");
        if (domainObj == null) return null;
        return switch (domainObj.toString()) {
            case "AFTERSALES" -> "intent_aftersales_troubleshoot";
            case "TECH" -> "intent_tech_doc";
            case "PRODUCT" -> "intent_product_spec";
            default -> null;
        };
    }

    @Override
    public List<DocChunk> retrieve(String query, BusinessDomainEnum domain, int topK) {
        long start = System.currentTimeMillis();

        SearchRequest.Builder reqBuilder = SearchRequest.builder()
                .query(query)
                .topK(topK)
                .similarityThreshold(simLow);

        // 注:Spring AI filterExpression 语法可能需要调整。
        // M3 默认不传 filter(domain 在客户端过滤),如需服务端过滤后续调整。
        // if (domain != null) {
        //     reqBuilder.filterExpression("domain == '" + domain.name() + "'");
        // }

        List<Document> hits = vectorStore.similaritySearch(reqBuilder.build());

        List<DocChunk> chunks = new ArrayList<>();
        for (Document d : hits) {
            DocChunk c = mapToChunk(d);
            // 客户端 domain 过滤
            if (domain == null
                    || (c.getMetadata() != null && domain.equals(c.getMetadata().getDomain()))) {
                chunks.add(c);
            }
        }

        long cost = System.currentTimeMillis() - start;
        log.info("MilvusVectorRetriever retrieved, query={}, domain={}, topK={}, hits={}, latencyMs={}",
                query, domain, topK, chunks.size(), cost);
        return chunks;
    }

    private DocChunk mapToChunk(Document d) {
        DocChunk c = new DocChunk();
        c.setId(d.getId());
        c.setContent(d.getText());

        DocMetadata m = new DocMetadata();
        m.setDocId((String) d.getMetadata().getOrDefault("doc_id", ""));
        Object domObj = d.getMetadata().get("domain");
        if (domObj != null) {
            try {
                m.setDomain(BusinessDomainEnum.valueOf(domObj.toString()));
            } catch (IllegalArgumentException ignored) {
                m.setDomain(BusinessDomainEnum.UNKNOWN);
            }
        }
        m.setSourcePath((String) d.getMetadata().get("source_path"));
        m.setTitleH1((String) d.getMetadata().get("title_h1"));
        m.setTitleH2((String) d.getMetadata().get("title_h2"));
        m.setTitleH3((String) d.getMetadata().get("title_h3"));
        Object idx = d.getMetadata().get("chunk_index");
        if (idx instanceof Number) {
            m.setChunkIndex(((Number) idx).intValue());
        }
        m.setIngestedAt((String) d.getMetadata().get("ingested_at"));
        c.setMetadata(m);

        if (d.getScore() != null) {
            c.setSimilarity(d.getScore().doubleValue());
        }
        return c;
    }
}
