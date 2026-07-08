package com.hmoob.supportcopilot.rag.ingestion;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.chunker.SemanticChunker;
import com.hmoob.supportcopilot.rag.embedding.EmbeddingService;
import com.hmoob.supportcopilot.rag.parser.DocumentParser;
import com.hmoob.supportcopilot.rag.parser.ParsedDocument;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class IngestionService {

    private final List<DocumentParser> parsers;
    private final SemanticChunker chunker;
    private final EmbeddingService embeddingService;
    /** ObjectProvider:dev/test profile 排除 Milvus autoconfig 时,VectorStore 不可用 */
    private final ObjectProvider<VectorStore> vectorStoreProvider;

    public IngestionService(List<DocumentParser> parsers,
                            SemanticChunker chunker,
                            EmbeddingService embeddingService,
                            ObjectProvider<VectorStore> vectorStoreProvider) {
        this.parsers = parsers;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStoreProvider = vectorStoreProvider;
    }

    public int ingest(InputStream inputStream, String sourcePath, BusinessDomainEnum domain) {
        VectorStore vectorStore = vectorStoreProvider.getIfAvailable();
        if (ObjectUtil.isNull(vectorStore)) {
            log.warn("VectorStore not available (Milvus autoconfig excluded), skip ingest. sourcePath={}", sourcePath);
            return 0;
        }

        DocumentParser parser = selectParser(sourcePath);
        ParsedDocument parsed = parser.parse(inputStream, sourcePath);

        DocMetadata baseMeta = new DocMetadata();
        baseMeta.setDocId(sourcePath);
        baseMeta.setDomain(domain);
        baseMeta.setSourcePath(sourcePath);
        baseMeta.setIngestedAt(LocalDate.now().toString());

        List<DocChunk> chunks = chunker.chunk(parsed, baseMeta);
        if (CollUtil.isEmpty(chunks)) {
            log.warn("No chunks produced from sourcePath={}", sourcePath);
            return 0;
        }

        List<Document> documents = chunks.stream()
                .map(this::toSpringAiDocument)
                .toList();
        vectorStore.add(documents);

        log.info("Ingested sourcePath={}, domain={}, chunkCount={}",
                sourcePath, domain, chunks.size());
        return chunks.size();
    }

    private DocumentParser selectParser(String sourcePath) {
        String ext = extractExtension(sourcePath);
        return parsers.stream()
                .filter(p -> p.supportedExtension().equalsIgnoreCase(ext))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "No parser found for extension: " + ext));
    }

    private String extractExtension(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return "";
        }
        return path.substring(dot + 1);
    }

    private Document toSpringAiDocument(DocChunk chunk) {
        Map<String, Object> metadata = new HashMap<>();
        DocMetadata m = chunk.getMetadata();
        metadata.put("doc_id", m.getDocId());
        metadata.put("domain", m.getDomain().name());
        metadata.put("source_path", m.getSourcePath());
        metadata.put("title_h1", m.getTitleH1() == null ? "" : m.getTitleH1());
        metadata.put("title_h2", m.getTitleH2() == null ? "" : m.getTitleH2());
        metadata.put("title_h3", m.getTitleH3() == null ? "" : m.getTitleH3());
        metadata.put("chunk_index", m.getChunkIndex());
        metadata.put("ingested_at", m.getIngestedAt() == null ? "" : m.getIngestedAt());
        return new Document(chunk.getContent(), metadata);
    }
}
