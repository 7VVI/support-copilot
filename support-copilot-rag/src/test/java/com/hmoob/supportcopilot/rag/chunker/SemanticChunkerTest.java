package com.hmoob.supportcopilot.rag.chunker;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.parser.ParsedDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemanticChunkerTest {

    private SemanticChunker chunker;

    @BeforeEach
    void setUp() {
        chunker = new SemanticChunker();
        chunker.chunkSize = 100;
        chunker.chunkOverlap = 20;
    }

    @Test
    void chunk_eachSectionBecomesChunk() {
        ParsedDocument doc = new ParsedDocument();
        doc.setSourcePath("test.md");
        doc.getSections().add(sectionOf("H1", "Title 1", "Content for section 1"));
        doc.getSections().add(sectionOf("H2", "Title 2", "Content for section 2"));

        DocMetadata base = new DocMetadata();
        base.setDocId("doc-1");
        base.setDomain(BusinessDomainEnum.AFTERSALES);
        base.setSourcePath("test.md");

        List<DocChunk> chunks = chunker.chunk(doc, base);
        assertEquals(2, chunks.size());
        assertEquals("Title 1", chunks.get(0).getMetadata().getTitleH1());
        assertEquals("Title 2", chunks.get(1).getMetadata().getTitleH2());
    }

    @Test
    void chunk_longSectionSplit_intoMultipleChunks() {
        ParsedDocument doc = new ParsedDocument();
        doc.setSourcePath("long.md");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            sb.append("0123456789");
        }
        doc.getSections().add(sectionOf("H1", "Long", sb.toString()));

        DocMetadata base = new DocMetadata();
        base.setDocId("doc-2");
        base.setDomain(BusinessDomainEnum.PRODUCT);

        List<DocChunk> chunks = chunker.chunk(doc, base);
        assertTrue(chunks.size() >= 2, "Long section should be split into multiple chunks");
    }

    @Test
    void chunk_preservesMetadataInEachChunk() {
        ParsedDocument doc = new ParsedDocument();
        doc.setSourcePath("test.md");
        doc.getSections().add(sectionOf("H1", "T1", "Content"));

        DocMetadata base = new DocMetadata();
        base.setDocId("doc-x");
        base.setDomain(BusinessDomainEnum.TECH);
        base.setSourcePath("test.md");

        List<DocChunk> chunks = chunker.chunk(doc, base);
        DocChunk first = chunks.get(0);
        assertNotNull(first.getMetadata());
        assertEquals("doc-x", first.getMetadata().getDocId());
        assertEquals(BusinessDomainEnum.TECH, first.getMetadata().getDomain());
        assertEquals(0, first.getMetadata().getChunkIndex());
    }

    private ParsedDocument.Section sectionOf(String level, String heading, String content) {
        ParsedDocument.Section s = new ParsedDocument.Section();
        s.setHeadingLevel(level);
        s.setHeadingText(heading);
        s.setContent(content);
        return s;
    }
}
