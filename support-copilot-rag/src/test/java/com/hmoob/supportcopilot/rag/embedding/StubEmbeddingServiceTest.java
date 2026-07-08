package com.hmoob.supportcopilot.rag.embedding;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubEmbeddingServiceTest {

    private final StubEmbeddingService service = new StubEmbeddingService();

    @Test
    void dimension_isPositive() {
        assertTrue(service.dimension() > 0);
    }

    @Test
    void embed_sameText_producesSameVector() {
        float[] v1 = service.embed("hello world");
        float[] v2 = service.embed("hello world");
        assertEquals(v1.length, v2.length);
        for (int i = 0; i < v1.length; i++) {
            assertEquals(v1[i], v2[i], 1e-6);
        }
    }

    @Test
    void embedBatch_returnsAllVectors() {
        List<float[]> result = service.embedBatch(List.of("a", "b", "c"));
        assertEquals(3, result.size());
    }

    @Test
    void embed_similarTexts_haveHigherSimilarityThanUnrelated() {
        float[] v1 = service.embed("产品A错误码 E102");
        float[] v2 = service.embed("产品A错误码");
        float[] v3 = service.embed("今天天气不错");

        double simRelated = cosine(v1, v2);
        double simUnrelated = cosine(v1, v3);
        assertTrue(simRelated > simUnrelated,
                "Similar texts should have higher cosine similarity. related=" + simRelated + ", unrelated=" + simUnrelated);
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-9);
    }
}
