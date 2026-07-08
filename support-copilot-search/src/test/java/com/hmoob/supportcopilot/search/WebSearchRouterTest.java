package com.hmoob.supportcopilot.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WebSearchRouterTest {

    @Test
    void search_firstProviderSuccess_returnsItsResult() {
        WebSearchProvider stub = mock(WebSearchProvider.class);
        when(stub.providerName()).thenReturn("stub");
        WebSearchResponse expected = new WebSearchResponse();
        expected.setProvider("stub");
        expected.setSuccess(true);
        when(stub.search(any())).thenReturn(expected);

        WebSearchRouter router = new WebSearchRouter(List.of(stub), () -> List.of("stub"));
        WebSearchResponse resp = router.search(new WebSearchRequest());

        assertEquals("stub", resp.getProvider());
        assertTrue(resp.getSuccess());
    }

    @Test
    void search_firstProviderFails_fallsToSecond() {
        WebSearchProvider failing = mock(WebSearchProvider.class);
        when(failing.providerName()).thenReturn("tavily");
        when(failing.search(any())).thenReturn(WebSearchResponse.fail("tavily", "error"));

        WebSearchProvider fallback = mock(WebSearchProvider.class);
        when(fallback.providerName()).thenReturn("stub");
        WebSearchResponse ok = new WebSearchResponse();
        ok.setProvider("stub");
        ok.setSuccess(true);
        when(fallback.search(any())).thenReturn(ok);

        WebSearchRouter router = new WebSearchRouter(
                List.of(failing, fallback),
                () -> List.of("tavily", "stub")
        );
        WebSearchResponse resp = router.search(new WebSearchRequest());

        assertEquals("stub", resp.getProvider());
        assertTrue(resp.getSuccess());
    }

    @Test
    void search_allFail_returnsFailure() {
        WebSearchProvider failing = mock(WebSearchProvider.class);
        when(failing.providerName()).thenReturn("stub");
        when(failing.search(any())).thenReturn(WebSearchResponse.fail("stub", "err"));

        WebSearchRouter router = new WebSearchRouter(List.of(failing), () -> List.of("stub"));
        WebSearchResponse resp = router.search(new WebSearchRequest());

        assertEquals(false, resp.getSuccess());
    }
}
