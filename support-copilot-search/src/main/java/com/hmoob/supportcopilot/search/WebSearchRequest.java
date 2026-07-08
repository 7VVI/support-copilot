package com.hmoob.supportcopilot.search;

import lombok.Data;

import java.util.Set;

@Data
public class WebSearchRequest {
    private String query;
    private Integer topK = 5;
    private Integer timeoutMs = 5000;
    private Boolean includeAnswer = false;
    private Set<String> domains;
}
