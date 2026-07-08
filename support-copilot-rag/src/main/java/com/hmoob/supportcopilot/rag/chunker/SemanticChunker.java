package com.hmoob.supportcopilot.rag.chunker;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.rag.parser.ParsedDocument;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
public class SemanticChunker {

    public int chunkSize = 512;
    public int chunkOverlap = 64;

    public List<DocChunk> chunk(ParsedDocument doc, DocMetadata baseMeta) {
        List<DocChunk> chunks = new ArrayList<>();
        if (CollUtil.isEmpty(doc.getSections())) {
            return chunks;
        }

        int chunkIndex = 0;
        for (ParsedDocument.Section section : doc.getSections()) {
            if (StrUtil.isBlank(section.getContent())) {
                continue;
            }

            List<String> pieces = splitBySize(section.getContent(), chunkSize, chunkOverlap);
            for (String piece : pieces) {
                DocChunk c = new DocChunk();
                c.setContent(piece);

                DocMetadata m = copyMeta(baseMeta);
                applyHeading(m, section.getHeadingLevel(), section.getHeadingText());
                m.setChunkIndex(chunkIndex++);
                c.setMetadata(m);

                chunks.add(c);
            }
        }

        log.info("SemanticChunker chunked, sourcePath={}, chunkCount={}",
                doc.getSourcePath(), chunks.size());
        return chunks;
    }

    private List<String> splitBySize(String text, int size, int overlap) {
        List<String> result = new ArrayList<>();
        if (text.length() <= size) {
            result.add(text);
            return result;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + size, text.length());
            result.add(text.substring(start, end));
            if (end >= text.length()) {
                break;
            }
            start = end - overlap;
            if (start < 0) start = 0;
        }
        return result;
    }

    private DocMetadata copyMeta(DocMetadata base) {
        DocMetadata m = new DocMetadata();
        m.setDocId(base.getDocId());
        m.setDomain(base.getDomain());
        m.setSourcePath(base.getSourcePath());
        m.setSourceUrl(base.getSourceUrl());
        m.setIngestedAt(base.getIngestedAt());
        return m;
    }

    private void applyHeading(DocMetadata m, String level, String heading) {
        if ("H1".equals(level)) m.setTitleH1(heading);
        else if ("H2".equals(level)) m.setTitleH2(heading);
        else if ("H3".equals(level)) m.setTitleH3(heading);
    }
}
