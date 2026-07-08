package com.hmoob.supportcopilot.intent.l3;

import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class L3LlmClassifierTest {

    private L3LlmClassifier classifier;
    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec requestSpec;
    private ChatClient.CallResponseSpec callSpec;
    private IntentCatalogLoader catalogLoader;

    @BeforeEach
    void setUp() {
        catalogLoader = new IntentCatalogLoader();
        catalogLoader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        catalogLoader.load();

        chatClient = mock(ChatClient.class);
        requestSpec = mock(ChatClient.ChatClientRequestSpec.class);
        callSpec = mock(ChatClient.CallResponseSpec.class);

        when(chatClient.prompt(any(Prompt.class))).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callSpec);

        classifier = new L3LlmClassifier(chatClient, catalogLoader);
        classifier.confidenceThreshold = 0.75;
    }

    private void mockLlmResponse(String json) {
        ChatResponse resp = new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
        when(callSpec.chatResponse()).thenReturn(resp);
    }

    @Test
    void classify_highConfidence_passesThreshold() {
        mockLlmResponse("{\"top_intent\":\"intent_aftersales_troubleshoot\",\"confidence\":0.9,\"is_in_domain\":true,\"extracted_slots\":{\"errorCode\":\"E102\"}}");

        L3LlmClassifier.ClassifyResult r = classifier.classify("产品A错误码 E102", List.of());
        assertEquals("intent_aftersales_troubleshoot", r.getIntentId());
        assertEquals(0.9, r.getConfidence());
        assertTrue(classifier.isConfident(r));
        assertTrue(r.getIsInDomain());
    }

    @Test
    void classify_lowConfidence_failsThreshold() {
        mockLlmResponse("{\"top_intent\":\"intent_aftersales_usage\",\"confidence\":0.5,\"is_in_domain\":true,\"extracted_slots\":{}}");

        L3LlmClassifier.ClassifyResult r = classifier.classify("嗯那个啥", List.of());
        assertFalse(classifier.isConfident(r));
    }

    @Test
    void classify_outOfDomain_returnsIsInDomainFalse() {
        mockLlmResponse("{\"top_intent\":\"\",\"confidence\":0.1,\"is_in_domain\":false,\"extracted_slots\":{}}");

        L3LlmClassifier.ClassifyResult r = classifier.classify("asdfghjkl", List.of());
        assertEquals(LayerEnum.L3_LLM, r.getFinalLayer());
        assertFalse(r.getIsInDomain());
    }

    @Test
    void classify_invalidJson_returnsLowConfidenceDefault() {
        mockLlmResponse("not valid json");
        L3LlmClassifier.ClassifyResult r = classifier.classify("anything", List.of());
        assertEquals(0.0, r.getConfidence());
        assertFalse(r.getIsInDomain());
    }

    /**
     * 回归守卫:FallbackChatModel 在所有候选都失败后会抛 FallbackException(RuntimeException 子类)。
     * L3LlmClassifier 的 catch (Exception) 必须仍然兜住,返回 confidence=0 / isInDomain=false 的
     * stub 结果 —— 此处用同样继承自 RuntimeException 的异常模拟"所有候选模型已耗尽"场景。
     */
    @Test
    void classify_chatClientThrowsFallbackExhausted_returnsLowConfidenceStub() {
        when(requestSpec.call()).thenThrow(new RuntimeException("simulated all candidates exhausted"));

        L3LlmClassifier.ClassifyResult r = classifier.classify("anything", List.of());

        assertEquals(0.0, r.getConfidence(),
                "fallback exhausted exception must trigger low-confidence stub");
        assertFalse(r.getIsInDomain(),
                "fallback exhausted exception must trigger out-of-domain stub");
    }

    /**
     * 验证指代类 query(如"农机产品呢")在给定 sessionId 时,历史会被拼进 prompt,
     * 让 LLM 能结合上轮"中海达有哪些海洋产品"分类,而不是孤立看 4 字片段。
     */
    @Test
    @SuppressWarnings("unchecked")
    void classify_withSessionId_injectsRecentHistoryIntoPrompt() {
        ChatMemory memory = mock(ChatMemory.class);
        when(memory.get("s1")).thenReturn(List.of(
                new UserMessage("中海达有哪些海洋产品"),
                new AssistantMessage("iBoat BSA、iBoat BSB 等。")
        ));
        ObjectProvider<ChatMemory> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(memory);

        L3LlmClassifier withMemory = new L3LlmClassifier(chatClient, catalogLoader, provider);
        mockLlmResponse("{\"top_intent\":\"intent_aftersales_usage\",\"confidence\":0.9,\"is_in_domain\":true,\"extracted_slots\":{}}");

        withMemory.classify("农机产品呢", List.of(), "s1");

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatClient).prompt(captor.capture());
        String prompt = captor.getValue().getContents();
        assertTrue(prompt.contains("【最近对话】"), "prompt should include recent-history section");
        assertTrue(prompt.contains("中海达有哪些海洋产品"), "prior user query should appear in prompt");
        assertTrue(prompt.contains("农机产品呢"), "current query should still appear");
    }

    @Test
    @SuppressWarnings("unchecked")
    void classify_noSessionId_omitsHistorySection() {
        ChatMemory memory = mock(ChatMemory.class);
        ObjectProvider<ChatMemory> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(memory);

        L3LlmClassifier withMemory = new L3LlmClassifier(chatClient, catalogLoader, provider);
        mockLlmResponse("{\"top_intent\":\"x\",\"confidence\":0.5,\"is_in_domain\":true,\"extracted_slots\":{}}");

        withMemory.classify("hello", List.of());
        verify(memory, org.mockito.Mockito.never()).get(any());

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatClient).prompt(captor.capture());
        assertFalse(captor.getValue().getContents().contains("【最近对话】"));
    }
}
