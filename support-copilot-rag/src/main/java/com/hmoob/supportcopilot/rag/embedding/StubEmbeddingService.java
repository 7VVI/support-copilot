package com.hmoob.supportcopilot.rag.embedding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.embedding", name = "impl", havingValue = "stub", matchIfMissing = true)
public class StubEmbeddingService implements EmbeddingService {

    private static final int DIMENSION = 256;

    @Override
    public int dimension() {
        return DIMENSION;
    }

    @Override
    public float[] embed(String text) {
        float[] v = new float[DIMENSION];
        if (text == null || text.isEmpty()) {
            return v;
        }
        for (int i = 0; i < text.length() - 1; i++) {
            String gram = text.substring(i, i + 2);
            int bucket = Math.abs(gram.hashCode()) % DIMENSION;
            v[bucket] += 1.0f;
        }
        double norm = 0;
        for (float f : v) norm += f * f;
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < DIMENSION; i++) v[i] /= norm;
        }
        return v;
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        List<float[]> result = new ArrayList<>();
        for (String t : texts) {
            result.add(embed(t));
        }
        return result;
    }
}
