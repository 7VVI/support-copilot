package com.hmoob.supportcopilot.search;

public interface WebSearchProvider {

    WebSearchResponse search(WebSearchRequest request);

    String providerName();
}
