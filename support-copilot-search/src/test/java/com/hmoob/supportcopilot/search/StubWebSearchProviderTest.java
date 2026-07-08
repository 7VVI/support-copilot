package com.hmoob.supportcopilot.search;

import com.hmoob.supportcopilot.search.provider.StubWebSearchProvider;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubWebSearchProviderTest {

    private final StubWebSearchProvider provider = new StubWebSearchProvider();

    @Test
    void providerName_isStub() {
        assertEquals("stub", provider.providerName());
    }

    @Test
    void search_returnsSuccessEmptyResults() {
        WebSearchRequest req = new WebSearchRequest();
        req.setQuery("test");

        WebSearchResponse resp = provider.search(req);

        assertNotNull(resp);
        assertEquals("stub", resp.getProvider());
        assertTrue(resp.getSuccess());
        assertTrue(resp.getResults() == null || resp.getResults().isEmpty());
    }
}
