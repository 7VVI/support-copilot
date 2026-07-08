package com.hmoob.supportcopilot.rag.parser;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class MarkdownDocParserTest {

    private final MarkdownDocParser parser = new MarkdownDocParser();

    @Test
    void supportedExtension_isMd() {
        assertEquals("md", parser.supportedExtension());
    }

    @Test
    void parse_sampleMarkdown_returnsSections() throws Exception {
        try (InputStream is = new ClassPathResource("samples/aftersales-faq.md").getInputStream()) {
            ParsedDocument doc = parser.parse(is, "aftersales-faq.md");

            assertNotNull(doc);
            assertEquals("aftersales-faq.md", doc.getSourcePath());
            assertFalse(doc.getSections().isEmpty());

            boolean hasH1 = doc.getSections().stream()
                    .anyMatch(s -> "H1".equals(s.getHeadingLevel()));
            assertEquals(true, hasH1);
        }
    }

    @Test
    void parse_h1Heading_capturesTitle() throws Exception {
        try (InputStream is = new ClassPathResource("samples/aftersales-faq.md").getInputStream()) {
            ParsedDocument doc = parser.parse(is, "aftersales-faq.md");

            ParsedDocument.Section h1 = doc.getSections().stream()
                    .filter(s -> "H1".equals(s.getHeadingLevel()))
                    .findFirst()
                    .orElseThrow();

            assertEquals("产品 A 售后 FAQ", h1.getHeadingText().trim());
        }
    }
}
