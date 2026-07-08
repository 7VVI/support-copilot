package com.hmoob.supportcopilot.rag.embedding;

import java.util.List;

public interface EmbeddingService {

    int dimension();

    float[] embed(String text);

    List<float[]> embedBatch(List<String> texts);
}
