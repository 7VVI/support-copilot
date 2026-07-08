package com.hmoob.supportcopilot.domain.entity;

import lombok.Data;

@Data
public class WebResult {
    private String title;
    private String url;
    private String snippet;
    private String content;
    private Integer relevanceScore;
}
