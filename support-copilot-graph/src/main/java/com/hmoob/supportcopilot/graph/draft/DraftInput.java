package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.Data;

import java.util.List;

@Data
public class DraftInput {
    private String userQuery;
    private String sessionId;
    private List<DocChunk> ragContext;
    private List<WebResult> webContext;
    private BusinessDomainEnum domain;
    /** 重试时非空 */
    private String previousDraft;
    /** 重试时非空 */
    private String reflectionFeedback;
}
