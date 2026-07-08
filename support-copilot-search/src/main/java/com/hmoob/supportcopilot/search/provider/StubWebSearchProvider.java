package com.hmoob.supportcopilot.search.provider;

import com.hmoob.supportcopilot.search.WebSearchProvider;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Stub Web Search Provider —— 返回空结果。
 *
 * <p>显式 opt-in:仅当 {@code agent.search.impl=stub} 时装配。
 * 默认不装配,真实 provider(如 ZhiPu)通过各自条件激活。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.search", name = "impl", havingValue = "stub")
public class StubWebSearchProvider implements WebSearchProvider {

    @Override
    public WebSearchResponse search(WebSearchRequest request) {
        log.info("StubWebSearchProvider.search - query={}", request.getQuery());

        WebSearchResponse resp = new WebSearchResponse();
        resp.setProvider("stub");
        resp.setSuccess(true);
        resp.setResults(List.of());
        resp.setDirectAnswer(null);
        resp.setLatencyMs(0L);
        return resp;
    }

    @Override
    public String providerName() {
        return "stub";
    }
}
