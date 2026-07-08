package com.hmoob.supportcopilot.domain.entity;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.Data;

import java.util.List;

@Data
public class Intent {
    private String id;
    private String name;
    private String description;
    /** 业务域标签,用于路由到对应 RAG collection */
    private BusinessDomainEnum domain;
    private List<String> keywords;
    private List<String> examples;
    private List<String> representativeQueries;
    private List<SlotDefinition> requiredSlots;
    /** 是否需要联网搜索 */
    private Boolean needsWebSearch = false;
}
