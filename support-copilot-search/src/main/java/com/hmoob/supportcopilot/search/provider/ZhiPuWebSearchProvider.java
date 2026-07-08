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
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 智谱 Web Search Provider (https://open.bigmodel.cn/api/paas/v4/web_search)。
 *
 * <p>启用方式:{@code application.yml} 配置 {@code agent.search.zhipu.api-key}。
 * 未配置时 Bean 不装配,由 {@link WebSearchRouter} 走下一个 provider。</p>
 *
 * <p>支持的检索引擎:{@code search_std} / {@code search_pro} / {@code search_pro_sogou}
 * / {@code search_pro_quark},通过 {@code agent.search.zhipu.search-engine} 切换。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.search.zhipu", name = "api-key")
public class ZhiPuWebSearchProvider implements WebSearchProvider {

    private static final String PROVIDER_NAME = "zhipu";
    private static final String ZHIPU_API_URL = "https://open.bigmodel.cn/api/paas/v4/web_search";

    private static final int COUNT_MIN = 1;
    private static final int COUNT_MAX = 50;
    private static final int COUNT_DEFAULT = 5;

    private static final int SCORE_START = 90;
    private static final int SCORE_DECAY = 8;
    private static final int SCORE_FLOOR = 50;

    private final String apiKey;
    private final String searchEngine;
    private final boolean searchIntent;
    private final String contentSize;
    private final String searchRecencyFilter;
    private final RestClient restClient;

    public ZhiPuWebSearchProvider(
            @Value("${agent.search.zhipu.api-key}") String apiKey,
            @Value("${agent.search.zhipu.search-engine:search_std}") String searchEngine,
            @Value("${agent.search.zhipu.search-intent:true}") boolean searchIntent,
            @Value("${agent.search.zhipu.content-size:}") String contentSize,
            @Value("${agent.search.zhipu.search-recency-filter:}") String searchRecencyFilter,
            @Value("${agent.search.zhipu.connect-timeout-ms:2000}") int connectTimeoutMs,
            @Value("${agent.search.zhipu.read-timeout-ms:5000}") int readTimeoutMs) {
        this.apiKey = apiKey;
        this.searchEngine = searchEngine;
        this.searchIntent = searchIntent;
        this.contentSize = contentSize;
        this.searchRecencyFilter = searchRecencyFilter;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        this.restClient = RestClient.builder()
                .baseUrl(ZHIPU_API_URL)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(factory)
                .build();
    }

    @Override
    public WebSearchResponse search(WebSearchRequest request) {
        long start = System.currentTimeMillis();

        if (StrUtil.isBlank(apiKey)) {
            return WebSearchResponse.fail(PROVIDER_NAME, "no api-key configured");
        }

        String query = request.getQuery();
        try {
            Map<String, Object> body = buildBody(query, resolveCount(request.getTopK()));
            Map<?, ?> response = restClient.post()
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(Map.class);

            long cost = System.currentTimeMillis() - start;
            return parseResponse(response, cost);
        } catch (Exception e) {
            log.error("ZhiPu search failed, query={}", query, e);
            return WebSearchResponse.fail(PROVIDER_NAME, e.getMessage());
        }
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    private Map<String, Object> buildBody(String query, int count) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("search_query", query);
        payload.put("search_engine", searchEngine);
        payload.put("search_intent", searchIntent);
        payload.put("count", count);
        if (StrUtil.isNotBlank(contentSize)) {
            payload.put("content_size", contentSize);
        }
        if (StrUtil.isNotBlank(searchRecencyFilter)) {
            payload.put("search_recency_filter", searchRecencyFilter);
        }
        return payload;
    }

    @SuppressWarnings("unchecked")
    private WebSearchResponse parseResponse(Map<?, ?> response, long latencyMs) {
        WebSearchResponse resp = new WebSearchResponse();
        resp.setProvider(PROVIDER_NAME);
        resp.setSuccess(true);
        resp.setLatencyMs(latencyMs);

        List<WebResult> webResults = new ArrayList<>();
        Object searchResult = response.get("search_result");
        if (searchResult instanceof List<?> list) {
            int score = SCORE_START;
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> m)) {
                    continue;
                }
                WebResult wr = new WebResult();
                wr.setTitle(asString(m.get("title"), "智谱搜索结果"));
                wr.setUrl(asString(m.get("link"), ""));
                wr.setContent(asString(m.get("content"), ""));
                wr.setSnippet(buildSnippet(m));
                wr.setRelevanceScore(score);
                webResults.add(wr);
                score = Math.max(SCORE_FLOOR, score - SCORE_DECAY);
            }
        }
        resp.setResults(webResults);
        log.info("ZhiPu search success, results={}, latencyMs={}", webResults.size(), latencyMs);
        return resp;
    }

    private String buildSnippet(Map<?, ?> m) {
        StringBuilder sb = new StringBuilder();
        String content = asString(m.get("content"), "");
        if (StrUtil.isNotBlank(content)) {
            sb.append(content);
        }
        String media = asString(m.get("media"), "");
        if (StrUtil.isNotBlank(media)) {
            appendSpaceIfNeeded(sb).append('[').append(media).append(']');
        }
        String publishDate = asString(m.get("publish_date"), "");
        if (StrUtil.isNotBlank(publishDate)) {
            appendSpaceIfNeeded(sb).append(publishDate);
        }
        return sb.toString();
    }

    private StringBuilder appendSpaceIfNeeded(StringBuilder sb) {
        return sb.length() > 0 ? sb.append(' ') : sb;
    }

    private String asString(Object value, String defaultValue) {
        return value != null ? String.valueOf(value) : defaultValue;
    }

    private int resolveCount(Integer topK) {
        if (topK == null) {
            return COUNT_DEFAULT;
        }
        return Math.min(Math.max(topK, COUNT_MIN), COUNT_MAX);
    }
}
