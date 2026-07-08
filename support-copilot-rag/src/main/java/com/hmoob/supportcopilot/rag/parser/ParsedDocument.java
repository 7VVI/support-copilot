package com.hmoob.supportcopilot.rag.parser;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class ParsedDocument {
    private String sourcePath;
    private String fullText;
    private List<Section> sections = new ArrayList<>();

    @Data
    public static class Section {
        private String headingLevel;
        private String headingText;
        private String content;
    }
}
