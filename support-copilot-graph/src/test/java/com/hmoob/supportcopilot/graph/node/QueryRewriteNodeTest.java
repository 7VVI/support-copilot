package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.messages.AssistantMessage;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QueryRewriteNodeTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ChatClient chatClient;
    private QueryRewriteNode node;
    private GraphRetrievalProperties.MultiQuery multiQueryConfig;

    /** Exposed at class scope so regression tests can verify spec.system(...) capture. */
    private ChatClient.ChatClientRequestSpec spec;

    @BeforeEach
    void setUp() {
        chatClient = mock(ChatClient.class);
        multiQueryConfig = new GraphRetrievalProperties.MultiQuery();
        multiQueryConfig.setEnabled(true);
        multiQueryConfig.setCount(3);
        multiQueryConfig.setTemperature(0.2);
        node = new QueryRewriteNode(chatClient, objectMapper, multiQueryConfig);
    }

    @Test
    void apply_normalQuery_returnsPrimaryAndQueries() {
        stubJsonReply(chatClient, "{\"primary\":\"E102 错误码 故障排查\","
                + "\"queries\":[\"E102 错误码 故障排查\",\"E102 错误\",\"E102 故障\"]}");

        OverAllState state = buildState("我想问一下 E102 是什么错误",
                buildIntent(BusinessDomainEnum.AFTERSALES, null));

        Map<String, Object> update = node.apply(state);

        assertEquals("E102 错误码 故障排查", update.get(StateKeys.REWRITTEN_QUERY));
        assertEquals(3, ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).size());
        assertEquals("E102 错误码 故障排查",
                ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).get(0));
    }

    @Test
    void apply_comparativeQuery_splitsIntoSeparateQueries() {
        // 用户原始 Bug 用例:对比类查询应被拆分
        stubJsonReply(chatClient, "{\"primary\":\"中海达SLAM RTK 相比 小蝶RTK 独有功能\","
                + "\"queries\":[\"中海达SLAM RTK 相比 小蝶RTK 独有功能\","
                + "\"中海达 SLAM RTK 功能 特性\",\"小蝶 RTK 功能 特性\"]}");

        OverAllState state = buildState("中海达slam rtk有什么功能是小蝶rtk没有的",
                buildIntent(BusinessDomainEnum.PRODUCT, null));

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(3, queries.size());
        // 至少应包含针对两个产品的独立检索
        boolean hasZhd = queries.stream().anyMatch(q -> q.toString().contains("中海达") || q.toString().contains("SLAM"));
        boolean hasXiaodie = queries.stream().anyMatch(q -> q.toString().contains("小蝶"));
        assertTrue(hasZhd, "should contain a query targeting 中海达/SLAM");
        assertTrue(hasXiaodie, "should contain a query targeting 小蝶");
    }

    @Test
    void apply_chatClientNull_fallsBackToUserQuery() {
        QueryRewriteNode nullClientNode = new QueryRewriteNode(null, objectMapper, multiQueryConfig);

        OverAllState state = buildState("原始查询内容",
                buildIntent(BusinessDomainEnum.TECH, null));

        Map<String, Object> update = nullClientNode.apply(state);

        assertEquals("原始查询内容", update.get(StateKeys.REWRITTEN_QUERY));
        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(1, queries.size());
        assertEquals("原始查询内容", queries.get(0));
    }

    @Test
    void apply_llmThrows_fallsBackToUserQuery() {
        stubNoReplyThrowing(chatClient, new RuntimeException("LLM timeout"));

        OverAllState state = buildState("fallback query",
                buildIntent(BusinessDomainEnum.PRODUCT, null));

        Map<String, Object> update = node.apply(state);

        assertEquals("fallback query", update.get(StateKeys.REWRITTEN_QUERY));
        assertEquals("fallback query",
                ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).get(0));
    }

    /**
     * 回归守卫:FallbackChatModel 在所有候选都失败后会抛 FallbackException(RuntimeException 子类)。
     * QueryRewriteNode 的 catch (Exception) 必须仍然兜住,降级为 REWRITTEN_QUERY=原 userQuery。
     * 此处用同样继承自 RuntimeException 的异常模拟"所有候选模型已耗尽"场景。
     */
    @Test
    void apply_llmThrowsFallbackExhausted_fallsBackToUserQuery() {
        stubNoReplyThrowing(chatClient, new RuntimeException("simulated all candidates exhausted"));

        OverAllState state = buildState("fallback exhausted query",
                buildIntent(BusinessDomainEnum.PRODUCT, null));

        Map<String, Object> update = node.apply(state);

        assertEquals("fallback exhausted query", update.get(StateKeys.REWRITTEN_QUERY),
                "fallback exhausted exception must trigger passthrough to user query");
        assertEquals("fallback exhausted query",
                ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).get(0),
                "fallback exhausted exception must trigger single-element queries list");
    }

    @Test
    void apply_corruptJson_fallsBackToUserQuery() {
        stubReply(chatClient, "not a json {");

        OverAllState state = buildState("raw query", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("raw query", update.get(StateKeys.REWRITTEN_QUERY));
    }

    @Test
    void apply_primaryEmptyButQueriesNonEmpty_primaryTakesFromQueries0() {
        stubJsonReply(chatClient, "{\"primary\":\"\","
                + "\"queries\":[\"first\",\"second\"]}");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("first", update.get(StateKeys.REWRITTEN_QUERY));
    }

    @Test
    void apply_primaryDiffersFromQueries0_forcesQueries0EqualsPrimary() {
        stubJsonReply(chatClient, "{\"primary\":\"primary-wins\","
                + "\"queries\":[\"different-first\",\"second\"]}");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("primary-wins", update.get(StateKeys.REWRITTEN_QUERY));
        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals("primary-wins", queries.get(0), "queries[0] must equal primary");
        assertEquals("second", queries.get(1), "remaining queries preserved");
    }

    @Test
    void apply_llmReturnsPrimaryOnlyWithoutQueries_normalizesToListOfPrimary() {
        // LLM 返回 {"primary":"only-primary"} 不带 queries 字段,Jackson 把 queries 设为 null
        stubJsonReply(chatClient, "{\"primary\":\"only-primary\"}");

        OverAllState state = buildState("raw-user-query", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("only-primary", update.get(StateKeys.REWRITTEN_QUERY),
                "primary should be preserved");
        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(1, queries.size(), "queries should fall back to [primary]");
        assertEquals("only-primary", queries.get(0));
    }

    @Test
    void apply_multiQueryDisabled_fallsBackToLegacySingleStringPath() {
        multiQueryConfig.setEnabled(false);
        node = new QueryRewriteNode(chatClient, objectMapper, multiQueryConfig);

        stubReply(chatClient, "legacy rewritten single");

        OverAllState state = buildState("raw", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("legacy rewritten single", update.get(StateKeys.REWRITTEN_QUERY));
        assertTrue(update.get(StateKeys.REWRITTEN_QUERIES) == null
                || ((List<?>) update.get(StateKeys.REWRITTEN_QUERIES)).isEmpty(),
                "REWRITTEN_QUERIES should not be populated when multi-query disabled");
    }

    @Test
    void apply_blankUserQuery_fallsBackToBlank() {
        stubJsonReply(chatClient, "{\"primary\":\"x\",\"queries\":[\"x\"]}");

        OverAllState state = buildState("", null);

        Map<String, Object> update = node.apply(state);

        assertEquals("", update.get(StateKeys.REWRITTEN_QUERY));
    }

    /**
     * 回归守卫:确保 system prompt 真正传到 LLM,而非旧版 bug(构造好 system 字符串却未传递)。
     * 这里用 ArgumentCaptor 抓取 spec.system(...) 实参,断言含 count=3、JSON 关键字、queries 字段。
     */
    @Test
    void apply_multiQueryEnabled_passesSystemPromptWithCountAndJsonSchema() {
        stubJsonReply(chatClient, "{\"primary\":\"x\",\"queries\":[\"x\",\"y\",\"z\"]}");

        OverAllState state = buildState("any", null);
        node.apply(state);

        org.mockito.ArgumentCaptor<String> sysCaptor =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(spec).system(sysCaptor.capture());
        String captured = sysCaptor.getValue();
        assertTrue(captured.contains("3"), "system prompt should contain configured count=3");
        assertTrue(captured.contains("JSON"), "system prompt should mention JSON format");
        assertTrue(captured.contains("queries"), "system prompt should mention queries field");
    }

    /**
     * 用户原始 bug:对比类查询 LLM 把 queries[2] 写成跟 primary 重复的对比语义,
     * 后处理应该把它改写为针对缺失一方(A)的独立检索。
     */
    @Test
    void apply_compareQuery_withDuplicateCompareSubQuery_rewritesToMissingSide() {
        stubJsonReply(chatClient, "{\"primary\":\"小蝶RTK与放样王RTK的功能差异\","
                + "\"queries\":[\"小蝶RTK与放样王RTK的功能差异\","
                + "\"放样王RTK的功能\","
                + "\"小蝶RTK和放样王RTK功能对比\"]}");

        OverAllState state = buildState("小蝶RTK和放样王RTK有什么功能差异", null);

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(3, queries.size(), "query count should not change");
        assertEquals("小蝶RTK与放样王RTK的功能差异", queries.get(0), "primary preserved");
        assertEquals("放样王RTK的功能", queries.get(1), "non-duplicate preserved");
        assertEquals("小蝶RTK的功能", queries.get(2),
                "duplicate compare query should be rewritten to cover missing side A");
    }

    @Test
    void apply_compareQuery_alreadySplitCorrectly_noRewrite() {
        stubJsonReply(chatClient, "{\"primary\":\"A与B的功能差异\","
                + "\"queries\":[\"A与B的功能差异\",\"A的功能\",\"B的功能\"]}");

        OverAllState state = buildState("A和B有什么功能差异", null);

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals("A的功能", queries.get(1));
        assertEquals("B的功能", queries.get(2));
    }

    @Test
    void apply_nonCompareQuery_skipsComparePostProcess() {
        // primary 不匹配对比类正则 → 后处理不触发,queries 原样保留
        stubJsonReply(chatClient, "{\"primary\":\"A的价格\","
                + "\"queries\":[\"A的价格\",\"A价格多少\",\"A多少钱\"]}");

        OverAllState state = buildState("A多少钱", null);

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(3, queries.size());
        assertEquals("A价格多少", queries.get(1));
        assertEquals("A多少钱", queries.get(2));
    }

    /**
     * queries[1..N-1] 中 A、B 都已覆盖,第 4 条仍是重复对比语义 → 没有替代目标,保留原 query。
     */
    @Test
    void apply_compareQuery_bothSidesCovered_keepsDuplicateAsIs() {
        stubJsonReply(chatClient, "{\"primary\":\"A和B的功能差异\","
                + "\"queries\":[\"A和B的功能差异\","
                + "\"A的功能\","
                + "\"B的功能\","
                + "\"A和B功能对比\"]}");

        OverAllState state = buildState("A和B有什么功能差异", null);

        Map<String, Object> update = node.apply(state);

        List<?> queries = (List<?>) update.get(StateKeys.REWRITTEN_QUERIES);
        assertEquals(4, queries.size(), "no rewrite when both sides already covered");
        assertEquals("A和B功能对比", queries.get(3),
                "duplicate kept as-is when no missing side to fill");
    }

    private void stubReply(ChatClient client, String reply) {
        spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        ChatResponse chatResp = mock(ChatResponse.class);
        Generation gen = mock(Generation.class);
        AssistantMessage msg = new AssistantMessage(reply);

        when(client.prompt()).thenReturn(spec);
        when(spec.system(anyString())).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.options(org.mockito.ArgumentMatchers.<ChatOptions>any())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    /**
     * 用抛异常的 call() 桩覆盖 stubReply(用于 apply_llmThrows_fallsBackToUserQuery)。
     */
    private void stubNoReplyThrowing(ChatClient client, RuntimeException ex) {
        spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(client.prompt()).thenReturn(spec);
        when(spec.system(anyString())).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.options(org.mockito.ArgumentMatchers.<ChatOptions>any())).thenReturn(spec);
        when(spec.call()).thenThrow(ex);
    }

    private void stubJsonReply(ChatClient client, String json) {
        stubReply(client, json);
    }

    private OverAllState buildState(String userQuery, IntentMatchVO intent) {
        OverAllState state = mock(OverAllState.class);
        when(state.value("userQuery")).thenReturn(Optional.ofNullable(userQuery));
        when(state.value("intentResult")).thenReturn(Optional.ofNullable(intent));
        return state;
    }

    private IntentMatchVO buildIntent(BusinessDomainEnum domain, Boolean needsWebSearch) {
        IntentMatchVO intent = new IntentMatchVO();
        intent.setDomain(domain);
        intent.setNeedsWebSearch(needsWebSearch);
        return intent;
    }
}
