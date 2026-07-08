package com.hmoob.supportcopilot.search.provider;

import com.hmoob.supportcopilot.search.WebSearchProvider;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;

import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tavily Web Search Provider (https://tavily.com)
 * 启用方式: application.yml 设置 agent.search.tavily.api-key
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.search.tavily", name = "api-key")
public class TavilyWebSearchProvider implements WebSearchProvider {

    private static final String TAVILY_API_URL = "https://api.tavily.com/search";

    @Value("${agent.search.tavily.api-key}")
    private String apiKey;

    @Value("${agent.search.tavily.timeout-ms:5000}")
    private int timeoutMs;

    private final RestClient restClient;

    public TavilyWebSearchProvider() {
        this.restClient = RestClient.builder()
                .baseUrl(TAVILY_API_URL)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public WebSearchResponse search(WebSearchRequest request) {
        long start = System.currentTimeMillis();

        if (StrUtil.isBlank(apiKey)) {
            return WebSearchResponse.fail("tavily", "no api-key configured");
        }

        try {
            Map<String, Object> body = Map.of(
                    "query", request.getQuery(),
                    "max_results", request.getTopK() != null ? request.getTopK() : 5,
                    "include_answer", request.getIncludeAnswer() != null && request.getIncludeAnswer()
            );

            Map<?, ?> response = restClient.post()
                    .header("Authorization", "Bearer " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(Map.class);

            long cost = System.currentTimeMillis() - start;
            return parseTavilyResponse(response, cost);
        } catch (Exception e) {
            log.error("Tavily search failed, query={}", request.getQuery(), e);
            return WebSearchResponse.fail("tavily", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private WebSearchResponse parseTavilyResponse(Map<?, ?> response, long latencyMs) {
        WebSearchResponse resp = new WebSearchResponse();
        resp.setProvider("tavily");
        resp.setSuccess(true);
        resp.setLatencyMs(latencyMs);

        Object answer = response.get("answer");
        if (answer instanceof String s) {
            resp.setDirectAnswer(s);
        }

        Object results = response.get("results");
        List<WebResult> webResults = new ArrayList<>();
        if (results instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    WebResult wr = new WebResult();
                    wr.setTitle((String) m.get("title"));
                    wr.setUrl((String) m.get("url"));
                    wr.setSnippet((String) m.get("content"));
                    Object score = m.get("score");
                    if (score instanceof Number n) {
                        wr.setRelevanceScore((int)(n.doubleValue() * 100));
                    }
                    webResults.add(wr);
                }
            }
        }
        resp.setResults(webResults);
        log.info("Tavily search success, results={}, latencyMs={}", webResults.size(), latencyMs);
        return resp;
    }

    @Override
    public String providerName() {
        return "tavily";
    }
}
