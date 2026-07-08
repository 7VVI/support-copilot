package com.hmoob.supportcopilot.search;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
@Component
public class WebSearchRouter {

    private final List<WebSearchProvider> providers;
    private final Supplier<List<String>> preferredOrderSupplier;

    @Autowired
    public WebSearchRouter(
            List<WebSearchProvider> providers,
            @Value("${agent.search.preferred-order:zhipu}") String preferredOrderCsv
    ) {
        this.providers = providers;
        this.preferredOrderSupplier = () -> List.of(preferredOrderCsv.split(","));
    }

    public WebSearchRouter(List<WebSearchProvider> providers, Supplier<List<String>> preferredOrderSupplier) {
        this.providers = providers;
        this.preferredOrderSupplier = preferredOrderSupplier;
    }

    public WebSearchResponse search(WebSearchRequest request) {
        Map<String, WebSearchProvider> byName = providers.stream()
                .collect(Collectors.toMap(WebSearchProvider::providerName, p -> p));

        for (String name : preferredOrderSupplier.get()) {
            WebSearchProvider provider = byName.get(name.trim());
            if (provider == null) {
                log.warn("WebSearch provider '{}' not registered, skipping", name);
                continue;
            }
            try {
                WebSearchResponse resp = provider.search(request);
                if (resp.getSuccess() != null && resp.getSuccess()) {
                    return resp;
                }
                log.warn("WebSearch provider '{}' returned failure: {}", name, resp.getErrorMsg());
            } catch (Exception e) {
                log.warn("WebSearch provider '{}' threw: {}", name, e.getMessage());
            }
        }
        return WebSearchResponse.fail("router", "all_providers_failed");
    }
}
