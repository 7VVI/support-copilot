package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmDraftStrategyTest {

    private ChatClient aftersalesClient;
    private ChatClient techClient;
    private ChatClient productClient;
    private LlmDraftStrategy strategy;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        aftersalesClient = mock(ChatClient.class);
        techClient = mock(ChatClient.class);
        productClient = mock(ChatClient.class);
        ObjectProvider<ChatClient> aftersales = mockProvider(aftersalesClient);
        ObjectProvider<ChatClient> tech = mockProvider(techClient);
        ObjectProvider<ChatClient> product = mockProvider(productClient);
        ObjectProvider<org.springframework.ai.chat.memory.ChatMemory> noMemory =
                org.mockito.Mockito.mock(ObjectProvider.class);
        when(noMemory.getIfAvailable()).thenReturn(null);
        strategy = new LlmDraftStrategy(aftersales, tech, product, noMemory);
    }

    @Test
    void generate_nullClients_fallsBackToStubConcatenation() {
        // 用 null ObjectProvider 重构 strategy
        ObjectProvider<ChatClient> empty = Mockito.mock(ObjectProvider.class);
        when(empty.getIfAvailable()).thenReturn(null);
        ObjectProvider<org.springframework.ai.chat.memory.ChatMemory> emptyMem = Mockito.mock(ObjectProvider.class);
        when(emptyMem.getIfAvailable()).thenReturn(null);
        LlmDraftStrategy noLlm = new LlmDraftStrategy(empty, empty, empty, emptyMem);

        DraftInput input = new DraftInput();
        input.setUserQuery("E102");
        input.setRagContext(List.of());
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = noLlm.generate(input);
        assertTrue(draft.contains("关于「E102」"));
        assertTrue(draft.contains("没有找到相关资料"));
    }

    @Test
    void generate_withAftersalesClient_routesToAftersalesAndReturnsLlmText() {
        stubChatClientReply(aftersalesClient, "售后回复内容");

        DraftInput input = buildInput(BusinessDomainEnum.AFTERSALES);
        assertEquals("售后回复内容", strategy.generate(input));
    }

    @Test
    void generate_withTechClient_routesToTech() {
        stubChatClientReply(techClient, "技术回复");
        assertEquals("技术回复", strategy.generate(buildInput(BusinessDomainEnum.TECH)));
    }

    @Test
    void generate_withProductClient_routesToProduct() {
        stubChatClientReply(productClient, "产品回复");
        assertEquals("产品回复", strategy.generate(buildInput(BusinessDomainEnum.PRODUCT)));
    }

    @Test
    void generate_llmThrows_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(aftersalesClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("LLM timeout"));

        DraftInput input = buildInput(BusinessDomainEnum.AFTERSALES);
        String draft = strategy.generate(input);
        assertTrue(draft.contains("关于「query」"));  // stub 兜底
    }

    /**
     * 回归守卫:FallbackChatModel 在所有候选都失败后会抛 FallbackException(RuntimeException 子类)。
     * 各 caller 的 catch (Exception) 必须仍然兜住 —— 此处用同样继承自 RuntimeException 的异常
     * 模拟"所有候选模型已耗尽"场景,确保 stub 兜底路径未来不被破坏。
     */
    @Test
    void generate_llmThrowsFallbackExhausted_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(aftersalesClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("simulated all candidates exhausted"));

        DraftInput input = buildInput(BusinessDomainEnum.AFTERSALES);
        String draft = strategy.generate(input);

        assertTrue(org.apache.commons.lang3.StringUtils.isNotBlank(draft),
                "fallback exhausted exception must trigger stub draft, not propagate");
        assertTrue(draft.contains("关于「query」"),
                "stub draft should contain the templated user query marker");
    }

    @Test
    void strategyName_isLlm() {
        assertEquals("llm", strategy.strategyName());
    }

    @Test
    void generate_webContextPresent_appendsWebSupplementSectionAfterKb() {
        stubChatClientReply(aftersalesClient, "回复");

        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1("kb-title");
        c.setMetadata(m);
        c.setContent("kb-content");

        WebResult w = new WebResult();
        w.setTitle("web-title");
        w.setContent("web-content");
        w.setUrl("https://example.com");

        DraftInput input = new DraftInput();
        input.setUserQuery("query");
        input.setRagContext(List.of(c));
        input.setWebContext(List.of(w));
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        // 捕获 messages 列表(而不是 string 参数)
        org.mockito.ArgumentCaptor<java.util.List> captor = org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        strategy.generate(input);
        org.mockito.Mockito.verify(aftersalesClient).prompt();
        org.mockito.Mockito.verify(aftersalesClient.prompt()).messages(captor.capture());
        java.util.List<org.springframework.ai.chat.messages.Message> messages = captor.getValue();
        // 最后一个 message 是 userPrompt,检查其内容
        String prompt = messages.get(messages.size() - 1).getText();

        int kbIdx = prompt.indexOf("产品官方信息");
        int webIdx = prompt.indexOf("外部检索信息");
        assertTrue(kbIdx >= 0, "prompt missing product info section");
        assertTrue(webIdx >= 0, "prompt missing web info section");
        assertTrue(kbIdx < webIdx, "product info section must appear before web info section");
        assertTrue(prompt.contains("web-title"), "web title not in prompt");
        assertTrue(prompt.contains("https://example.com"), "web url not in prompt");
    }

    @Test
    void generate_webContextEmpty_omitsWebSupplementSection() {
        stubChatClientReply(aftersalesClient, "回复");

        DraftInput input = new DraftInput();
        input.setUserQuery("query");
        input.setRagContext(List.of());
        input.setWebContext(List.of());
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        // 捕获 messages 列表(而不是 string 参数)
        org.mockito.ArgumentCaptor<java.util.List> captor = org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        strategy.generate(input);
        org.mockito.Mockito.verify(aftersalesClient).prompt();
        org.mockito.Mockito.verify(aftersalesClient.prompt()).messages(captor.capture());
        java.util.List<org.springframework.ai.chat.messages.Message> messages = captor.getValue();
        String prompt = messages.get(messages.size() - 1).getText();

        assertTrue(!prompt.contains("外部检索信息"),
                "empty web context should omit web info section");
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<ChatClient> mockProvider(ChatClient client) {
        ObjectProvider<ChatClient> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(client);
        return p;
    }

    @SuppressWarnings("unchecked")
    private void stubChatClientReply(ChatClient client, String reply) {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        org.springframework.ai.chat.model.ChatResponse chatResp = mock(org.springframework.ai.chat.model.ChatResponse.class);
        org.springframework.ai.chat.model.Generation gen = mock(org.springframework.ai.chat.model.Generation.class);
        org.springframework.ai.chat.messages.AssistantMessage msg = new org.springframework.ai.chat.messages.AssistantMessage(reply);

        // 支持两种调用模式:
        // 1. client.prompt(String) - 无 history 时
        // 2. client.prompt().messages(List) - 有 history 时
        when(client.prompt(anyString())).thenReturn(spec);
        when(client.prompt()).thenReturn(spec);
        // 新调用链加了 .advisors(Consumer) 和 .messages(List),让 spec 自返回以保持链不断
        when(spec.advisors(any(java.util.function.Consumer.class))).thenReturn(spec);
        when(spec.messages(any(java.util.List.class))).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    private DraftInput buildInput(BusinessDomainEnum domain) {
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1("ref1");
        c.setMetadata(m);
        c.setContent("content1");

        DraftInput input = new DraftInput();
        input.setUserQuery("query");
        input.setRagContext(List.of(c));
        input.setDomain(domain);
        return input;
    }

    /**
     * 验证 history 中的 AssistantMessage 不会以"…"结尾 —— 这是导致 LLM 续写上一轮
     * 答案的根因(中文省略号让 LLM 误以为消息未说完)。
     */
    @Test
    @SuppressWarnings("unchecked")
    void loadHistory_assistantMessageNotEndsWithEllipsis_afterTruncation() {
        // 构造一段超过 ASSISTANT_TRUNCATE(160) 的 AssistantMessage
        String longReply = "这是一段非常长的客服回复内容，包含大量技术细节和操作步骤，".repeat(20)
                + "最后以一个完整句子结束。";

        org.springframework.ai.chat.memory.ChatMemory memory = org.mockito.Mockito.mock(
                org.springframework.ai.chat.memory.ChatMemory.class);
        org.springframework.ai.chat.messages.AssistantMessage longAssistant =
                new org.springframework.ai.chat.messages.AssistantMessage(longReply);
        org.springframework.ai.chat.messages.UserMessage userMsg =
                new org.springframework.ai.chat.messages.UserMessage("上轮问题");
        org.mockito.Mockito.when(memory.get("s1")).thenReturn(java.util.List.of(userMsg, longAssistant));

        ObjectProvider<org.springframework.ai.chat.memory.ChatMemory> memProvider =
                org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(memProvider.getIfAvailable()).thenReturn(memory);

        // aftersales client provider 返回 mock client
        ObjectProvider<ChatClient> aftersalesProvider = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(aftersalesProvider.getIfAvailable()).thenReturn(aftersalesClient);

        stubChatClientReply(aftersalesClient, "回复");

        LlmDraftStrategy strategyWithMemory = new LlmDraftStrategy(
                aftersalesProvider,
                org.mockito.Mockito.mock(ObjectProvider.class),
                org.mockito.Mockito.mock(ObjectProvider.class),
                memProvider);

        DraftInput input = new DraftInput();
        input.setUserQuery("新问题");
        input.setSessionId("s1");
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        strategyWithMemory.generate(input);

        org.mockito.ArgumentCaptor<java.util.List> captor =
                org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        org.mockito.Mockito.verify(aftersalesClient).prompt();
        org.mockito.Mockito.verify(aftersalesClient.prompt()).messages(captor.capture());

        java.util.List<org.springframework.ai.chat.messages.Message> messages = captor.getValue();
        for (org.springframework.ai.chat.messages.Message m : messages) {
            if (m.getMessageType() == org.springframework.ai.chat.messages.MessageType.ASSISTANT) {
                String text = m.getText();
                assertFalse(text.endsWith("…"),
                        "AssistantMessage must NOT end with '…' (causes LLM to continue), got: "
                                + (text.length() > 30 ? text.substring(text.length() - 30) : text));
                assertFalse(text.endsWith("..."),
                        "AssistantMessage must NOT end with '...', got: "
                                + (text.length() > 30 ? text.substring(text.length() - 30) : text));
            }
        }
    }

    /**
     * 模拟 10 轮对话,重复 3 次 —— 完全对齐用户要求的"至少验证 10 轮对话 3 次"。
     *
     * <p>每轮往 ChatMemory 累积 (UserMessage, longReply),然后调用 generate(),
     * 捕获传给 LLM 的 messages 列表。断言三件事:</p>
     * <ol>
     *   <li>任何 history 中的 AssistantMessage 都不以"…"或"..."结尾(根因保护)</li>
     *   <li>messages 列表的最后一条是 USER 类型,且包含当前 query(防止 query 错位)</li>
     *   <li>当前 query 不会出现在 history 的 AssistantMessage 里(防止续写上一轮)</li>
     * </ol>
     *
     * <p>使用 @RepeatedTest(3) 确保同一套 10 轮流程跑 3 遍,每次独立计数。</p>
     */
    @RepeatedTest(3)
    @SuppressWarnings("unchecked")
    void multiTurn_10Rounds_x3_noAnswerDeviation() {
        // 简易内存 ChatMemory:用 ArrayList 按 sessionId 存消息
        java.util.Map<String, java.util.List<org.springframework.ai.chat.messages.Message>> store =
                new java.util.concurrent.ConcurrentHashMap<>();
        org.springframework.ai.chat.memory.ChatMemory memory = new org.springframework.ai.chat.memory.ChatMemory() {
            @Override
            public void add(String sessionId, org.springframework.ai.chat.messages.Message message) {
                store.computeIfAbsent(sessionId, k -> new java.util.ArrayList<>()).add(message);
            }

            @Override
            public void add(String sessionId, java.util.List<org.springframework.ai.chat.messages.Message> messages) {
                store.computeIfAbsent(sessionId, k -> new java.util.ArrayList<>()).addAll(messages);
            }

            @Override
            public java.util.List<org.springframework.ai.chat.messages.Message> get(String sessionId) {
                return new java.util.ArrayList<>(store.getOrDefault(sessionId, java.util.List.of()));
            }

            @Override
            public void clear(String sessionId) {
                store.remove(sessionId);
            }
        };
        ObjectProvider<org.springframework.ai.chat.memory.ChatMemory> memProvider =
                org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(memProvider.getIfAvailable()).thenReturn(memory);

        ObjectProvider<ChatClient> aftersalesProvider = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(aftersalesProvider.getIfAvailable()).thenReturn(aftersalesClient);
        stubChatClientReply(aftersalesClient, "固定回复。");

        LlmDraftStrategy strategy = new LlmDraftStrategy(
                aftersalesProvider,
                org.mockito.Mockito.mock(ObjectProvider.class),
                org.mockito.Mockito.mock(ObjectProvider.class),
                memProvider);

        String[] queries = {
            "Q1你是谁", "Q2倾斜测量偏差", "Q3基准站连接失败", "Q4海洋产品列表",
            "Q5农机产品对比", "Q6上上个问题", "Q7SLAM RTK 参数", "Q8小蝶 RTK 校准",
            "Q9退货流程", "Q10V700S 规格"
        };
        // 每轮固定存入的长回复 —— 超过 160 字触发截断逻辑
        String longReply = "这是本轮客服的详细回复，包含多个操作步骤、技术参数和注意事项，"
                + "用于验证截断后不会以省略号结尾。" + "补充细节内容。".repeat(20) + "回复结束。";

        for (int turn = 0; turn < 10; turn++) {
            // 前面 9 轮:先往 memory 累积历史(模拟 FinalizeNode 的写入)
            if (turn > 0) {
                memory.add("e2e", new org.springframework.ai.chat.messages.UserMessage(queries[turn - 1]));
                memory.add("e2e", new org.springframework.ai.chat.messages.AssistantMessage(longReply));
            }

            // 重置 mock 以干净捕获本轮的 ChatClient 调用
            org.mockito.Mockito.reset(aftersalesClient);
            stubChatClientReply(aftersalesClient, "Turn" + turn + "Reply。");

            DraftInput input = new DraftInput();
            input.setUserQuery(queries[turn]);
            input.setSessionId("e2e");
            input.setDomain(BusinessDomainEnum.AFTERSALES);

            strategy.generate(input);

            org.mockito.ArgumentCaptor<java.util.List> captor =
                    org.mockito.ArgumentCaptor.forClass(java.util.List.class);
            org.mockito.Mockito.verify(aftersalesClient).prompt();
            org.mockito.Mockito.verify(aftersalesClient.prompt()).messages(captor.capture());

            java.util.List<org.springframework.ai.chat.messages.Message> sent = captor.getValue();

            // 断言 1:任何 AssistantMessage 都不以"…"结尾(根因保护)
            for (org.springframework.ai.chat.messages.Message m : sent) {
                if (m.getMessageType() == org.springframework.ai.chat.messages.MessageType.ASSISTANT) {
                    String t = m.getText();
                    assertFalse(t.endsWith("…"),
                            "Turn " + (turn + 1) + ": AssistantMessage ends with '…' — would trigger continuation");
                    assertFalse(t.endsWith("..."),
                            "Turn " + (turn + 1) + ": AssistantMessage ends with '...'");
                }
            }

            // 断言 2:最后一条消息必须是 USER,且必须包含当前 query
            org.springframework.ai.chat.messages.Message last = sent.get(sent.size() - 1);
            assertEquals(org.springframework.ai.chat.messages.MessageType.USER, last.getMessageType(),
                    "Turn " + (turn + 1) + ": last message must be USER type");
            assertTrue(last.getText().contains(queries[turn]),
                    "Turn " + (turn + 1) + ": last USER message must contain current query '"
                            + queries[turn] + "'");

            // 断言 3:history 中的 AssistantMessage 不能包含当前 query(否则说明续写了)
            String currentQuery = queries[turn];
            for (org.springframework.ai.chat.messages.Message m : sent) {
                if (m.getMessageType() == org.springframework.ai.chat.messages.MessageType.ASSISTANT) {
                    assertFalse(m.getText().contains(currentQuery),
                            "Turn " + (turn + 1) + ": history AssistantMessage contains current query '"
                                    + currentQuery + "' — indicates query misplacement");
                }
            }
        }
    }
}
