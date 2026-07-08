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
}
