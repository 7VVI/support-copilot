package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.rag.retrieval.VectorRetrievalService;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;
import com.hmoob.supportcopilot.search.WebSearchRouter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParallelRetrievalNodeTest {

    private VectorRetrievalService retrievalService;
    private WebSearchRouter webSearchRouter;
    private ExecutorService executor;

    private final GraphRetrievalProperties.Simhash defaultSimhash = simhashConfig(true, 3);

    @BeforeEach
    void setUp() {
        retrievalService = mock(VectorRetrievalService.class);
        webSearchRouter = mock(WebSearchRouter.class);
        executor = Executors.newFixedThreadPool(8);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        executor.awaitTermination(2, TimeUnit.SECONDS);
    }

    @Test
    void apply_threeQueries_fansOutToThreeRagAndThreeWebCalls() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "rag-content")));
        when(webSearchRouter.search(any(WebSearchRequest.class)))
                .thenReturn(webResp(newWeb("title", "url")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("original", "primary",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        verify(retrievalService, times(3)).retrieve(anyString(), any(), anyInt());
        verify(webSearchRouter, times(3)).search(any(WebSearchRequest.class));
        assertTrue(((List<?>) update.get("ragContext")).size() >= 1);
        assertTrue(((List<?>) update.get("webContext")).size() >= 1);
    }

    @Test
    void apply_dedupById_collapsesSameIdChunks() {
        DocChunk dup = newChunk("id-1", "content-1");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(dup));  // 3 个子查询都返回同一个 chunk

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(1, rag.size(), "duplicate id should collapse to 1");
    }

    @Test
    void apply_dedupBySimhash_collapsesNearDuplicateContent() {
        // 不同 id,内容为同 token 集合的不同排列(SimHash 距离 = 0)
        DocChunk c1 = newChunk("id-1", "中海达 SLAM RTK 高精度测绘设备");
        DocChunk c2 = newChunk("id-2", "高精度测绘设备 中海达 SLAM RTK");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(c1))
                .thenReturn(List.of(c2))
                .thenReturn(List.of());

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(1, rag.size(), "near-duplicate content (reordered tokens) should collapse via SimHash");
    }

    @Test
    void apply_simhashDisabled_keepsNearDuplicates() {
        DocChunk c1 = newChunk("id-1", "中海达 SLAM RTK 高精度测绘设备");
        DocChunk c2 = newChunk("id-2", "高精度测绘设备 中海达 SLAM RTK");
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(c1))
                .thenReturn(List.of(c2))
                .thenReturn(List.of());

        ParallelRetrievalNode node = new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, 5, 10, 10000, true, simhashConfig(false, 3));
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(2, rag.size(), "simhash disabled keeps both");
    }

    @Test
    void apply_mergeTopK_truncatesAfterDedup() {
        // 3 子查询,每个返回 5 个 unique chunk(content 含 query 前缀,避免 SimHash 误合)
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenAnswer(inv -> {
                    String q = inv.getArgument(0);
                    return List.of(
                            newChunk("id-" + q + "-1", q + "-content-1"),
                            newChunk("id-" + q + "-2", q + "-content-2"),
                            newChunk("id-" + q + "-3", q + "-content-3"),
                            newChunk("id-" + q + "-4", q + "-content-4"),
                            newChunk("id-" + q + "-5", q + "-content-5"));
                });

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(10, rag.size(), "should truncate to mergeTopK=10");
    }

    @Test
    void apply_emptyQueriesList_fallsBackToRewrittenQuery() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "content")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildState("original", "rewritten-only",
                BusinessDomainEnum.TECH, false);

        node.apply(state);

        verify(retrievalService).retrieve("rewritten-only", BusinessDomainEnum.TECH, 5);
    }

    @Test
    void apply_bothQueriesEmpty_fallsBackToUserQuery() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c1", "content")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildState("user-only", null, BusinessDomainEnum.TECH, false);

        node.apply(state);

        verify(retrievalService).retrieve("user-only", BusinessDomainEnum.TECH, 5);
    }

    @Test
    void apply_oneQueryThrows_othersStillWork() {
        when(retrievalService.retrieve(eqString("q1"), any(), anyInt()))
                .thenThrow(new RuntimeException("q1 failed"));
        when(retrievalService.retrieve(eqString("q2"), any(), anyInt()))
                .thenReturn(List.of(newChunk("c2", "content-2")));
        when(retrievalService.retrieve(eqString("q3"), any(), anyInt()))
                .thenReturn(List.of(newChunk("c3", "content-3")));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(2, rag.size(), "failed query's results should not block others");
    }

    @Test
    void apply_parallelDisabled_skipsWebEvenWithMultipleQueries() {
        when(retrievalService.retrieve(anyString(), any(), anyInt()))
                .thenReturn(List.of(newChunk("c", "content")));

        ParallelRetrievalNode node = newNode(false, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        verify(webSearchRouter, times(0)).search(any());
        assertTrue(((List<?>) update.get("webContext")).isEmpty());
    }

    @Test
    void apply_webDedupByUrl_collapsesSameUrl() {
        WebResult dup = newWeb("t", "https://dup.com");
        when(webSearchRouter.search(any(WebSearchRequest.class)))
                .thenReturn(webResp(dup));

        ParallelRetrievalNode node = newNode(true, 5, 10);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("q1", "q2", "q3"), BusinessDomainEnum.TECH, true);

        Map<String, Object> update = node.apply(state);

        List<?> web = (List<?>) update.get("webContext");
        assertEquals(1, web.size(), "duplicate URL should collapse to 1");
    }

    @Test
    void apply_overallTimeout_partialResultsReturned() throws InterruptedException {
        when(retrievalService.retrieve(eqString("slow"), any(), anyInt()))
                .thenAnswer(inv -> {
                    Thread.sleep(500);
                    return List.of(newChunk("late", "late"));
                });
        when(retrievalService.retrieve(eqString("fast"), any(), anyInt()))
                .thenReturn(List.of(newChunk("fast", "fast")));

        ParallelRetrievalNode node = new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, 5, 10, 50, true, defaultSimhash);
        OverAllState state = buildStateWithQueries("q", "p",
                List.of("slow", "fast"), BusinessDomainEnum.TECH, false);

        Map<String, Object> update = node.apply(state);

        // fast 在 50ms 内完成,slow 超时
        List<?> rag = (List<?>) update.get("ragContext");
        assertEquals(1, rag.size(), "fast future must complete within timeout; slow future returns empty");
        assertEquals("fast", ((DocChunk) rag.get(0)).getContent(),
                "the surviving chunk must be the fast one, not the timed-out slow one");
    }

    private ParallelRetrievalNode newNode(boolean parallelEnabled, int topK, int mergeTopK) {
        return new ParallelRetrievalNode(
                retrievalService, webSearchRouter, executor, topK, mergeTopK, 10000,
                parallelEnabled, defaultSimhash);
    }

    private GraphRetrievalProperties.Simhash simhashConfig(boolean enabled, int threshold) {
        GraphRetrievalProperties.Simhash s = new GraphRetrievalProperties.Simhash();
        s.setEnabled(enabled);
        s.setThreshold(threshold);
        return s;
    }

    /** Mockito ArgumentMatcher eq for String — wrapper to keep imports clean. */
    private static String eqString(String s) {
        return org.mockito.ArgumentMatchers.eq(s);
    }

    private OverAllState buildState(String userQuery, String rewritten,
                                    BusinessDomainEnum domain, boolean needsWebSearch) {
        return buildStateWithQueries(userQuery, rewritten, null, domain, needsWebSearch);
    }

    private OverAllState buildStateWithQueries(String userQuery, String rewritten,
                                               List<String> queries,
                                               BusinessDomainEnum domain, boolean needsWebSearch) {
        OverAllState state = mock(OverAllState.class);
        when(state.value("userQuery")).thenReturn(Optional.ofNullable(userQuery));
        when(state.value("rewrittenQuery")).thenReturn(Optional.ofNullable(rewritten));
        when(state.value("rewrittenQueries")).thenReturn(Optional.ofNullable(queries));
        IntentMatchVO intent = new IntentMatchVO();
        intent.setDomain(domain);
        intent.setNeedsWebSearch(needsWebSearch);
        when(state.value("intentResult")).thenReturn(Optional.of(intent));
        return state;
    }

    private DocChunk newChunk(String id, String content) {
        DocChunk c = new DocChunk();
        c.setId(id);
        c.setContent(content);
        return c;
    }

    private WebResult newWeb(String title, String url) {
        WebResult w = new WebResult();
        w.setTitle(title);
        w.setUrl(url);
        return w;
    }

    private WebSearchResponse webResp(WebResult result) {
        WebSearchResponse resp = new WebSearchResponse();
        resp.setSuccess(true);
        resp.setResults(List.of(result));
        return resp;
    }
}
