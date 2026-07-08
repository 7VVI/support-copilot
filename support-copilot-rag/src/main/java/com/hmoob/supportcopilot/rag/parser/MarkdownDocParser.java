package com.hmoob.supportcopilot.rag.parser;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class MarkdownDocParser implements DocumentParser {

    @Override
    public String supportedExtension() {
        return "md";
    }

    @Override
    public ParsedDocument parse(InputStream inputStream, String sourcePath) {
        ParsedDocument doc = new ParsedDocument();
        doc.setSourcePath(sourcePath);

        List<String> lines = readAllLines(inputStream);
        doc.setFullText(String.join("\n", lines));

        String currentLevel = "正文";
        String currentHeading = "";
        StringBuilder currentContent = new StringBuilder();

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("### ")) {
                flushSection(doc, currentLevel, currentHeading, currentContent);
                currentLevel = "H3";
                currentHeading = trimmed.substring(4);
                currentContent = new StringBuilder();
            } else if (trimmed.startsWith("## ")) {
                flushSection(doc, currentLevel, currentHeading, currentContent);
                currentLevel = "H2";
                currentHeading = trimmed.substring(3);
                currentContent = new StringBuilder();
            } else if (trimmed.startsWith("# ")) {
                flushSection(doc, currentLevel, currentHeading, currentContent);
                currentLevel = "H1";
                currentHeading = trimmed.substring(2);
                currentContent = new StringBuilder();
            } else {
                currentContent.append(line).append("\n");
            }
        }
        flushSection(doc, currentLevel, currentHeading, currentContent);

        log.info("MarkdownDocParser parsed, sourcePath={}, sectionCount={}",
                sourcePath, doc.getSections().size());
        return doc;
    }

    private void flushSection(ParsedDocument doc, String level, String heading, StringBuilder content) {
        if (content.length() == 0 && heading.isEmpty()) {
            return;
        }
        ParsedDocument.Section section = new ParsedDocument.Section();
        section.setHeadingLevel(level);
        section.setHeadingText(heading);
        section.setContent(content.toString().trim());
        doc.getSections().add(section);
    }

    private List<String> readAllLines(InputStream is) {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } catch (IOException e) {
            log.error("Failed to read input stream", e);
            throw new IllegalStateException("Markdown parse failed", e);
        }
        return lines;
    }
}
