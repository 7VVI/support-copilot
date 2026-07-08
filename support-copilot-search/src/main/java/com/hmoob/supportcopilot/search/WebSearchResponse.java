package com.hmoob.supportcopilot.search;

import com.hmoob.supportcopilot.domain.entity.WebResult;
import lombok.Data;

import java.util.List;

@Data
public class WebSearchResponse {
    private String provider;
    private String directAnswer;
    private List<WebResult> results;
    private Long latencyMs;
    private Boolean success;
    private String errorMsg;

    public static WebSearchResponse fail(String provider, String errorMsg) {
        WebSearchResponse r = new WebSearchResponse();
        r.provider = provider;
        r.success = false;
        r.errorMsg = errorMsg;
        return r;
    }
}
