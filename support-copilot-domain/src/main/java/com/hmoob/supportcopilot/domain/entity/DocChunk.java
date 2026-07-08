package com.hmoob.supportcopilot.domain.entity;

import lombok.Data;

@Data
public class DocChunk {
    private String id;
    private String content;
    private DocMetadata metadata;
    private Double similarity;
}
