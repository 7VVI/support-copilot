package com.hmoob.supportcopilot.domain.entity;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.Data;

@Data
public class DocMetadata {
    private String docId;
    private BusinessDomainEnum domain;
    private String sourcePath;
    private String sourceUrl;
    private String titleH1;
    private String titleH2;
    private String titleH3;
    private Integer chunkIndex;
    private String ingestedAt;
}
