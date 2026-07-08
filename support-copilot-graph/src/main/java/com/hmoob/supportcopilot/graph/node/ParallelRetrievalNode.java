package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.hmoob.supportcopilot.common.text.SimhashUtil;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import com.hmoob.supportcopilot.rag.retrieval.VectorRetrievalService;
import com.hmoob.supportcopilot.search.WebSearchRequest;
import com.hmoob.supportcopilot.search.WebSearchResponse;
import com.hmoob.supportcopilot.search.WebSearchRouter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 并行检索节点:对 N 条子查询并行调用 RAG + WebSearch,合并后两层去重 + 截断。
 *
 * <p><b>扇出:</b>N 条子查询 × (1 RAG + 1 Web if parallelEnabled) = 最多 2N 个并发任务。
 * 单一总超时 (timeoutMs) 覆盖全部 future。</p>
 *
 * <p><b>降级链:</b>子查询 list 空 → [rewritten] → [userQuery]。任一 future 抛异常返回空 list。</p>
 *
 * <p><b>去重:</b>(1) DocChunk.id 精确 (2) 内容 SimHash 汉明距离 &lt; threshold;Web 按 URL 精确。
 * RAG 去重(SimHash 是 CPU 密集)与 Web 去重(纯内存)无依赖,并行执行,共享
 * {@link #DEDUP_TIMEOUT_MS} 总超时。</p>
 *
 * <p><b>截断:</b>去重后 RAG 结果截断到 mergeTopK,Web 不截断(数量本来就少)。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class ParallelRetrievalNode implements NodeAction {

    /**
     * dedup 阶段独立总超时(ms)。dedup 是纯内存操作(HashMap + SimHash 位运算),
     * 24 chunks 实测 <30ms,2 秒是非常宽裕的上限,且不挤占检索阶段的 timeoutMs 预算。
     */
    private static final long DEDUP_TIMEOUT_MS = 2000L;

    private final VectorRetrievalService retrievalService;
    private final WebSearchRouter webSearchRouter;
    private final ExecutorService executor;
    private final int topK;
    private final int mergeTopK;
    private final long timeoutMs;
    private final boolean parallelEnabled;
    private final GraphRetrievalProperties.Simhash simhashConfig;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        List<String> queries = resolveQueries(acc);
        if (queries.isEmpty()) {
            log.warn("ParallelRetrievalNode - all queries empty, returning empty contexts");
            return emptyContexts();
        }

        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) && ObjectUtil.isNotNull(intent.getDomain())
                ? intent.getDomain() : BusinessDomainEnum.AFTERSALES;

        List<CompletableFuture<List<DocChunk>>> ragFutures = queries.stream()
                .map(q -> supplyRag(q, domain))
                .toList();
        List<CompletableFuture<List<WebResult>>> webFutures = parallelEnabled
                ? queries.stream().map(this::supplyWeb).toList()
                : List.of();

        try {
            CompletableFuture.allOf(allOf(ragFutures, webFutures)).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("ParallelRetrievalNode - overall timeout after {}ms, queryCount={}", timeoutMs, queries.size());
        } catch (Exception e) {
            log.warn("ParallelRetrievalNode - wait failed, err={}", e.getMessage());
        }

        List<DocChunk> ragRaw = ragFutures.stream()
                .map(f -> f.getNow(List.of()))
                .flatMap(List::stream)
                .toList();
        List<WebResult> webRaw = webFutures.stream()
                .map(f -> f.getNow(List.of()))
                .flatMap(List::stream)
                .toList();

        // 并行去重:ragRaw 的 SimHash 计算是 CPU 密集,webRaw 的 URL 去重是纯内存,两者无依赖,可同时跑
        CompletableFuture<List<DocChunk>> ragDedupFuture = supplyDedupChunks(ragRaw);
        CompletableFuture<List<WebResult>> webDedupFuture = supplyDedupWeb(webRaw);
        try {
            CompletableFuture.allOf(ragDedupFuture, webDedupFuture)
                    .get(DEDUP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("ParallelRetrievalNode - dedup timeout after {}ms", DEDUP_TIMEOUT_MS);
        } catch (Exception e) {
            log.warn("ParallelRetrievalNode - dedup wait failed, err={}", e.getMessage());
        }

        List<DocChunk> ragFinal = ragDedupFuture.getNow(List.of()).stream()
                .limit(mergeTopK)
                .toList();
        List<WebResult> webFinal = webDedupFuture.getNow(List.of());

        emitRagEvent(ragFinal, domain);
        if (parallelEnabled) {
            emitWebEvent(webFinal);
        }

        log.info("ParallelRetrievalNode - queryCount={}, ragCalls={}, webCalls={}, "
                        + "ragRaw={}, webRaw={}, ragAfterDedup={}, webAfterDedup={}, parallelEnabled={}",
                queries.size(), ragFutures.size(), webFutures.size(),
                ragRaw.size(), webRaw.size(), ragFinal.size(), webFinal.size(), parallelEnabled);

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.RAG_CONTEXT, ragFinal);
        updates.put(StateKeys.WEB_CONTEXT, webFinal);
        return updates;
    }

    private List<String> resolveQueries(ChatStateAccessor acc) {
        List<String> queries = acc.getRewrittenQueries();
        if (CollUtil.isEmpty(queries)) {
            String single = acc.getRewrittenQuery();
            queries = StrUtil.isNotBlank(single) ? List.of(single) : List.of();
        }
        if (CollUtil.isEmpty(queries)) {
            String user = acc.getUserQuery();
            queries = StrUtil.isNotBlank(user) ? List.of(user) : List.of();
        }
        return queries.stream().filter(StrUtil::isNotBlank).distinct().toList();
    }

    private CompletableFuture<List<DocChunk>> supplyRag(String query, BusinessDomainEnum domain) {
        return CompletableFuture.supplyAsync(() -> {
            if (ObjectUtil.isNull(retrievalService)) {
                log.warn("ParallelRetrievalNode - retrievalService null, returning empty");
                return List.of();
            }
            try {
                return retrievalService.retrieve(query, domain, topK);
            } catch (Exception e) {
                log.warn("ParallelRetrievalNode - rag failed, query={}, err={}", query, e.getMessage());
                return List.of();
            }
        }, executor);
    }

    private CompletableFuture<List<WebResult>> supplyWeb(String query) {
        return CompletableFuture.supplyAsync(() -> {
            if (ObjectUtil.isNull(webSearchRouter)) {
                log.warn("ParallelRetrievalNode - webSearchRouter null, returning empty");
                return List.of();
            }
            try {
                WebSearchRequest req = new WebSearchRequest();
                req.setQuery(query);
                WebSearchResponse resp = webSearchRouter.search(req);
                return CollUtil.isEmpty(resp.getResults()) ? List.of() : resp.getResults();
            } catch (Exception e) {
                log.warn("ParallelRetrievalNode - web failed, query={}, err={}", query, e.getMessage());
                return List.of();
            }
        }, executor);
    }

    /**
     * 异步执行 RAG chunk 去重(id + SimHash)。复用检索阶段同一个 executor
     * (此时扇出 future 已完成,池子空闲)。executor 拒绝提交时回退同步执行,
     * 保证链路不挂。
     */
    private CompletableFuture<List<DocChunk>> supplyDedupChunks(List<DocChunk> raw) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return dedupChunks(raw);
                } catch (Exception e) {
                    log.warn("ParallelRetrievalNode - rag dedup failed, err={}", e.getMessage());
                    return List.of();
                }
            }, executor);
        } catch (Exception e) {
            log.warn("ParallelRetrievalNode - rag dedup supplyAsync rejected, fallback sync, err={}",
                    e.getMessage());
            return CompletableFuture.completedFuture(dedupChunks(raw));
        }
    }

    /**
     * 异步执行 Web 结果按 URL 去重。语义同 {@link #supplyDedupChunks(List)}。
     */
    private CompletableFuture<List<WebResult>> supplyDedupWeb(List<WebResult> raw) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return dedupWebByUrl(raw);
                } catch (Exception e) {
                    log.warn("ParallelRetrievalNode - web dedup failed, err={}", e.getMessage());
                    return List.of();
                }
            }, executor);
        } catch (Exception e) {
            log.warn("ParallelRetrievalNode - web dedup supplyAsync rejected, fallback sync, err={}",
                    e.getMessage());
            return CompletableFuture.completedFuture(dedupWebByUrl(raw));
        }
    }

    private CompletableFuture<Void> allOf(List<? extends CompletableFuture<?>> ragFutures,
                                          List<? extends CompletableFuture<?>> webFutures) {
        List<CompletableFuture<?>> all = new ArrayList<>();
        all.addAll(ragFutures);
        all.addAll(webFutures);
        return CompletableFuture.allOf(all.toArray(new CompletableFuture[0]));
    }

    private List<DocChunk> dedupChunks(List<DocChunk> raw) {
        List<DocChunk> afterId = dedupById(raw);
        return simhashConfig.isEnabled() ? dedupBySimhash(afterId, simhashConfig.getThreshold()) : afterId;
    }

    private List<DocChunk> dedupById(List<DocChunk> chunks) {
        Map<String, DocChunk> byId = new LinkedHashMap<>();
        List<DocChunk> noId = new ArrayList<>();
        for (DocChunk c : chunks) {
            if (StrUtil.isBlank(c.getId())) {
                // 无 id → 跳过 id 去重,直接保留(SimHash 层会处理近似重复)
                noId.add(c);
                continue;
            }
            byId.putIfAbsent(c.getId(), c);
        }
        List<DocChunk> result = new ArrayList<>(byId.values());
        result.addAll(noId);
        return result;
    }

    private List<DocChunk> dedupBySimhash(List<DocChunk> chunks, int threshold) {
        List<DocChunk> result = new ArrayList<>();
        List<Long> fingerprints = new ArrayList<>();
        for (DocChunk c : chunks) {
            if (StrUtil.isBlank(c.getContent())) {
                result.add(c);
                continue;
            }
            long fp = SimhashUtil.simhash(c.getContent());
            boolean dup = fingerprints.stream()
                    .anyMatch(existing -> Long.bitCount(existing ^ fp) < threshold);
            if (!dup) {
                result.add(c);
                fingerprints.add(fp);
            }
        }
        return result;
    }

    private List<WebResult> dedupWebByUrl(List<WebResult> results) {
        Map<String, WebResult> byUrl = new LinkedHashMap<>();
        List<WebResult> noUrl = new ArrayList<>();
        for (WebResult r : results) {
            if (StrUtil.isBlank(r.getUrl())) {
                // 无 url → 跳过去重,直接保留
                noUrl.add(r);
                continue;
            }
            byUrl.putIfAbsent(r.getUrl(), r);
        }
        List<WebResult> result = new ArrayList<>(byUrl.values());
        result.addAll(noUrl);
        return result;
    }

    private Map<String, Object> emptyContexts() {
        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.RAG_CONTEXT, List.of());
        updates.put(StateKeys.WEB_CONTEXT, List.of());
        return updates;
    }

    private void emitRagEvent(List<DocChunk> chunks, BusinessDomainEnum domain) {
        List<Map<String, String>> sources = chunks.stream()
                .map(c -> {
                    String title = ObjectUtil.isNotNull(c.getMetadata()) && ObjectUtil.isNotNull(c.getMetadata().getTitleH1())
                            ? c.getMetadata().getTitleH1() : "";
                    String content = ObjectUtil.isNotNull(c.getContent()) ? c.getContent() : "";
                    return Map.of("title", title, "content", content);
                })
                .toList();
        ChatEventBridge.emit("rag", Map.of(
                "sources", sources,
                "domain", domain.name(),
                "count", chunks.size()
        ));
    }

    private void emitWebEvent(List<WebResult> results) {
        ChatEventBridge.emit("web", Map.of(
                "count", results.size(),
                "results", results.stream()
                        .map(r -> Map.of(
                                "title", ObjectUtil.isNotNull(r.getTitle()) ? r.getTitle() : "",
                                "url", ObjectUtil.isNotNull(r.getUrl()) ? r.getUrl() : ""
                        ))
                        .toList()
        ));
    }
}
