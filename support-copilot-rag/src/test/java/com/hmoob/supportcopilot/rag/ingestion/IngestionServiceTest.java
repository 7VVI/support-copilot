package com.hmoob.supportcopilot.rag.ingestion;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.chunker.SemanticChunker;
import com.hmoob.supportcopilot.rag.embedding.EmbeddingService;
import com.hmoob.supportcopilot.rag.parser.MarkdownDocParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IngestionServiceTest {

    private IngestionService service;
    private VectorStore vectorStore;

    @BeforeEach
    void setUp() {
        MarkdownDocParser parser = new MarkdownDocParser();
        SemanticChunker chunker = new SemanticChunker();
        chunker.chunkSize = 100;
        chunker.chunkOverlap = 20;
        EmbeddingService embeddingService = mock(EmbeddingService.class);
        vectorStore = mock(VectorStore.class);

        @SuppressWarnings("unchecked")
        ObjectProvider<VectorStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(vectorStore);

        service = new IngestionService(
                List.of(parser),
                chunker,
                embeddingService,
                provider
        );
    }

    @Test
    void ingest_markdown_callsVectorStoreAdd() throws Exception {
        try (InputStream is = new ClassPathResource("samples/aftersales-faq.md").getInputStream()) {
            int count = service.ingest(is, "aftersales-faq.md", BusinessDomainEnum.AFTERSALES);
            assertTrue(count > 0);
            verify(vectorStore, times(1)).add(any(List.class));
        }
    }
}
