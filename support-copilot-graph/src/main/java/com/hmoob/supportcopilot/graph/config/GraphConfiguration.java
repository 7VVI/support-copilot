package com.hmoob.supportcopilot.graph.config;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.graph.draft.DraftStrategy;
import com.hmoob.supportcopilot.graph.node.FinalizeNode;
import com.hmoob.supportcopilot.graph.node.GenerateDraftNode;
import com.hmoob.supportcopilot.graph.node.IntentRecognizeNode;
import com.hmoob.supportcopilot.graph.node.LoadHistoryNode;
import com.hmoob.supportcopilot.graph.node.ParallelRetrievalNode;
import com.hmoob.supportcopilot.graph.node.QueryRewriteNode;
import com.hmoob.supportcopilot.graph.node.ReflectNode;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.state.StateValueReader;
import com.hmoob.supportcopilot.reflection.ReflectionStrategy;
import com.hmoob.supportcopilot.search.WebSearchRouter;
import com.hmoob.supportcopilot.intent.IntentRecognitionService;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import com.hmoob.supportcopilot.intent.config.IntentLayerProperties;
import com.hmoob.supportcopilot.intent.impl.IntentRecognitionServiceImpl;
import com.hmoob.supportcopilot.intent.l1.L1RuleMatcher;
import com.hmoob.supportcopilot.intent.l2.L2VectorRetriever;
import com.hmoob.supportcopilot.intent.l3.L3LlmClassifier;
import com.hmoob.supportcopilot.intent.l4.DialogStateStore;
import com.hmoob.supportcopilot.intent.l4.L4ClarificationHandler;
import com.hmoob.supportcopilot.intent.ood.OodHandler;
import com.hmoob.supportcopilot.rag.retrieval.VectorRetrievalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * 装配 chat 处理链:LoadHistory → IntentRecognize → (按 intent 路由) →
 * QueryRewrite → ParallelRetrieval → GenerateDraft → Reflect → Finalize。
 *
 * <p>关键约束:{@link IntentRecognitionServiceImpl} 与 {@link L3LlmClassifier} 刻意不标
 * {@code @Service}/ {@code @Component}(M2 阶段无运行期可用的 {@link ChatClient} Bean),
 * 这里通过 {@code @Bean} 显式装配,绕过 Spring 组件扫描。</p>
 */
@Configuration
@EnableConfigurationProperties(GraphRetrievalProperties.class)
public class GraphConfiguration {

    private static final Logger log = LoggerFactory.getLogger(GraphConfiguration.class);

    /** reflection 重写循环上限。默认 0 = 禁用重写(reflection 只打分)。配 agent.reflection.max-retry。 */
    private int reflectionMaxRetry = 0;

    /** 节点 key —— 与 StateGraph.addNode / addEdge / addConditionalEdges 共用。 */
    private static final String NODE_LOAD_HISTORY = "LOAD_HISTORY";
    private static final String NODE_INTENT = "INTENT";
    private static final String NODE_OOD = "OOD";
    private static final String NODE_CLARIFY = "CLARIFY";
    private static final String NODE_QUERY_REWRITE = "QUERY_REWRITE";
    private static final String NODE_PARALLEL_RETRIEVAL = "PARALLEL_RETRIEVAL";
    private static final String NODE_GENERATE_DRAFT = "GENERATE_DRAFT";
    private static final String NODE_REFLECT = "REFLECT";
    private static final String NODE_FINALIZE = "FINALIZE";

    /**
     * M2 设计:{@link IntentRecognitionServiceImpl} 非 {@code @Service},
     * 此处显式装配,解决 graph 节点依赖。
     *
     * <p>L1/L2/L4/OOD 的实现均为 {@code @Component}(见各模块),
     * 可由 Spring 直接注入;L3 因依赖 {@link ChatClient}(M2 阶段不可用)需手动构造,
     * 并通过 {@link ObjectProvider} 允许 ChatClient 缺失。</p>
     */
    @Bean
    public IntentRecognitionService intentRecognitionService(
            L1RuleMatcher l1,
            L2VectorRetriever l2,
            IntentCatalogLoader catalogLoader,
            L4ClarificationHandler l4,
            OodHandler ood,
            DialogStateStore stateStore,
            @Qualifier("chatClientIntent") ObjectProvider<ChatClient> chatClientProvider,
            ObjectProvider<ChatMemory> chatMemoryProvider,
            IntentLayerProperties layerProps) {

        ChatClient chatClient = chatClientProvider.getIfAvailable();
        L3LlmClassifier l3 = new L3LlmClassifier(chatClient, catalogLoader, chatMemoryProvider);

        log.info("Assembling IntentRecognitionServiceImpl, intentChatClientAvailable={}, layers={}/{}/{}",
                chatClient != null, layerProps.isL1Enabled(), layerProps.isL2Enabled(), layerProps.isL3Enabled());
        return new IntentRecognitionServiceImpl(l1, l2, l3, l4, ood, stateStore, layerProps);
    }

    /**
     * 装配 chat CompiledGraph。
     *
     * <p>路由策略(基于 IntentMatchVO):
     * <ul>
     *   <li>OOD → 直达 FINALIZE(shortcut)</li>
     *   <li>needUserResponse=true → CLARIFY 直达 FINALIZE(shortcut)</li>
     *   <li>其它 → QUERY_REWRITE → PARALLEL_RETRIEVAL → GENERATE_DRAFT</li>
     * </ul>
     * domain 在 PARALLEL_RETRIEVAL 节点从 state 读取,不再编码在拓扑里。</p>
     */
    @Bean
    public CompiledGraph chatCompiledGraph(
            IntentRecognitionService intentService,
            ObjectProvider<VectorRetrievalService> retrievalProvider,
            ReflectionStrategy reflectionStrategy,
            WebSearchRouter webSearchRouter,
            DraftStrategy draftStrategy,
            @Qualifier("chatClientQueryRewrite") ObjectProvider<ChatClient> rewriteClientProvider,
            ObjectProvider<ChatMemory> chatMemoryProvider,
            ExecutorService graphRetrievalExecutor,
            GraphRetrievalProperties retrievalProps,
            ObjectMapper objectMapper,
            @Value("${agent.rag.retrieve-top-k:5}") int ragTopK,
            @Value("${agent.reflection.max-retry:0}") int maxRetry) throws Exception {

        this.reflectionMaxRetry = maxRetry;
        VectorRetrievalService retrieval = retrievalProvider.getIfAvailable();
        ChatClient rewriteClient = rewriteClientProvider.getIfAvailable();
        ChatMemory chatMemory = chatMemoryProvider.getIfAvailable();

        LoadHistoryNode loadHistory = new LoadHistoryNode();
        IntentRecognizeNode intent = new IntentRecognizeNode(intentService);
        QueryRewriteNode queryRewrite = new QueryRewriteNode(
                rewriteClient, objectMapper, retrievalProps.getMultiQuery(),
                chatMemory);
        ParallelRetrievalNode parallelRetrieval = new ParallelRetrievalNode(
                retrieval, webSearchRouter, graphRetrievalExecutor,
                ragTopK,
                retrievalProps.getMergeTopK(),
                retrievalProps.getTimeoutMs(),
                retrievalProps.isParallelEnabled(),
                retrievalProps.getSimhash());
        GenerateDraftNode generateDraft = new GenerateDraftNode(draftStrategy);
        ReflectNode reflect = new ReflectNode(reflectionStrategy);
        FinalizeNode finalize = new FinalizeNode(chatMemory);

        Map<String, String> intentRoutes = new HashMap<>();
        intentRoutes.put(NODE_OOD, NODE_FINALIZE);
        intentRoutes.put(NODE_CLARIFY, NODE_FINALIZE);
        intentRoutes.put(NODE_QUERY_REWRITE, NODE_QUERY_REWRITE);

        Map<String, String> reflectRoutes = new HashMap<>();
        reflectRoutes.put("PASS", NODE_FINALIZE);
        reflectRoutes.put("RETRY", NODE_GENERATE_DRAFT);

        StateGraph graph = new StateGraph("chat", createKeyStrategyFactory());

        graph.addNode(NODE_LOAD_HISTORY, AsyncNodeAction.node_async(loadHistory));
        graph.addNode(NODE_INTENT, AsyncNodeAction.node_async(intent));
        graph.addNode(NODE_QUERY_REWRITE, AsyncNodeAction.node_async(queryRewrite));
        graph.addNode(NODE_PARALLEL_RETRIEVAL, AsyncNodeAction.node_async(parallelRetrieval));
        graph.addNode(NODE_GENERATE_DRAFT, AsyncNodeAction.node_async(generateDraft));
        graph.addNode(NODE_REFLECT, AsyncNodeAction.node_async(reflect));
        graph.addNode(NODE_FINALIZE, AsyncNodeAction.node_async(finalize));

        graph.addEdge(StateGraph.START, NODE_LOAD_HISTORY);
        graph.addEdge(NODE_LOAD_HISTORY, NODE_INTENT);
        graph.addConditionalEdges(NODE_INTENT, AsyncEdgeAction.edge_async(this::routeByIntent), intentRoutes);
        graph.addEdge(NODE_QUERY_REWRITE, NODE_PARALLEL_RETRIEVAL);
        graph.addEdge(NODE_PARALLEL_RETRIEVAL, NODE_GENERATE_DRAFT);
        graph.addEdge(NODE_GENERATE_DRAFT, NODE_REFLECT);
        graph.addConditionalEdges(NODE_REFLECT, AsyncEdgeAction.edge_async(this::routeByScore), reflectRoutes);
        graph.addEdge(NODE_FINALIZE, StateGraph.END);

        log.info("CompiledGraph assembled, retrievalAvailable={}, rewriteClientAvailable={}, parallelEnabled={}, multiQueryEnabled={}, reflectionStrategy={}",
                retrieval != null, rewriteClient != null,
                retrievalProps.isParallelEnabled(), retrievalProps.getMultiQuery().isEnabled(),
                reflectionStrategy.strategyName());
        return graph.compile();
    }

    /**
     * 构造 KeyStrategyFactory,预注册全部 StateKeys(SAA 1.1.x 用 KeyStrategyFactory
     * 替代了 1.0.x 的 OverAllStateFactory)。
     *
     * <p>spring-ai-alibaba-graph 的 {@link OverAllState#updateState(java.util.Map)}
     * 会按 {@code keyStrategies} 过滤更新:未注册的 key 会被静默丢弃。
     * 此处为每个 state key 注册 {@link ReplaceStrategy}(后写覆盖前写),
     * 保证节点返回的 Map 能正确写入状态。</p>
     */
    private KeyStrategyFactory createKeyStrategyFactory() {
        return () -> {
            ReplaceStrategy strategy = new ReplaceStrategy();
            Map<String, KeyStrategy> strategies = new HashMap<>();
            strategies.put(StateKeys.SESSION_ID, strategy);
            strategies.put(StateKeys.USER_QUERY, strategy);
            strategies.put(StateKeys.INTENT_RESULT, strategy);
            strategies.put(StateKeys.CLARIFY_QUESTION, strategy);
            strategies.put(StateKeys.RAG_CONTEXT, strategy);
            strategies.put(StateKeys.WEB_CONTEXT, strategy);
            strategies.put(StateKeys.REWRITTEN_QUERY, strategy);
            strategies.put(StateKeys.REWRITTEN_QUERIES, strategy);
            strategies.put(StateKeys.DRAFT_ANSWER, strategy);
            strategies.put(StateKeys.FINAL_ANSWER, strategy);
            strategies.put(StateKeys.FINAL_LAYER, strategy);
            strategies.put(StateKeys.NEED_USER_RESPONSE, strategy);
            strategies.put(StateKeys.RETRY_COUNT, strategy);
            // M5 新增:Reflection 相关 key
            strategies.put(StateKeys.REFLECTION_SCORE, strategy);
            strategies.put(StateKeys.REFLECTION_FEEDBACK, strategy);
            strategies.put(StateKeys.REFLECTION_NEEDS_REWRITE, strategy);
            return strategies;
        };
    }

    /**
     * 条件路由:依据 IntentMatchVO 选择下一节点 key。
     *
     * <p>规则:
     * <ul>
     *   <li>无 IntentMatchVO / finalLayer=OOD → NODE_OOD</li>
     *   <li>needUserResponse=true → NODE_CLARIFY</li>
     *   <li>其余正常流量 → NODE_QUERY_REWRITE</li>
     * </ul>
     */
    private String routeByIntent(OverAllState state) {
        IntentMatchVO intent = StateValueReader.get(state, StateKeys.INTENT_RESULT);
        if (intent == null) {
            return NODE_OOD;
        }
        if (intent.getFinalLayer() == LayerEnum.OOD) {
            return NODE_OOD;
        }
        if (Boolean.TRUE.equals(intent.getNeedUserResponse())) {
            return NODE_CLARIFY;
        }
        return NODE_QUERY_REWRITE;
    }

    /**
     * 条件路由:依据 Reflection 结果决定是否重写草稿。
     *
     * <p>规则:
     * <ul>
     *   <li>needsRewrite=false → PASS(直接 finalize)</li>
     *   <li>needsRewrite=true 且 retry &lt; maxRetry → RETRY(回到 generate_draft)</li>
     *   <li>retry ≥ maxRetry → PASS(避免无限循环)</li>
     * </ul>
     * 注:retry 计数由 {@link GenerateDraftNode#apply} 在每次进入时自增。</p>
     */
    private String routeByScore(OverAllState state) {
        Boolean needsRewrite = StateValueReader.get(state, StateKeys.REFLECTION_NEEDS_REWRITE, false);
        Integer retry = StateValueReader.get(state, StateKeys.RETRY_COUNT, 0);
        int maxRetry = reflectionMaxRetry;

        if (!Boolean.TRUE.equals(needsRewrite)) {
            return "PASS";
        }
        if (retry >= maxRetry) {
            return "PASS";
        }
        return "RETRY";
    }
}
