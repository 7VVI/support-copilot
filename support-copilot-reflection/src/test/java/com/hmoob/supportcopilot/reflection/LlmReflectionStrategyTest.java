package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LlmReflectionStrategyTest {

    private ChatClient reflectionClient;
    private ObjectProvider<ChatClient> provider;
    private LlmReflectionStrategy strategy;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        reflectionClient = mock(ChatClient.class);
        provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(reflectionClient);
        strategy = new LlmReflectionStrategy(provider, 7.0);
    }

    @Test
    void evaluate_parsesJsonScoreAndNeedsRewrite() {
        stubReply(reflectionClient, "{\"totalScore\":6.5,\"needsRewrite\":true,\"feedback\":\"补充步骤\"}");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(6.5, r.getTotalScore());
        assertTrue(r.getNeedsRewrite());
        assertEquals("补充步骤", r.getFeedback());
    }

    @Test
    void evaluate_passesThroughWhenScoreHigh() {
        stubReply(reflectionClient, "{\"totalScore\":9.0,\"needsRewrite\":false,\"feedback\":\"准确完整\"}");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(9.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_nullClient_fallsBackToStubPassthrough() {
        ObjectProvider<ChatClient> empty = mock(ObjectProvider.class);
        when(empty.getIfAvailable()).thenReturn(null);
        LlmReflectionStrategy noLlm = new LlmReflectionStrategy(empty, 7.0);

        ReflectionResult r = noLlm.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_llmThrows_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(reflectionClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("LLM error"));

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    @Test
    void evaluate_invalidJson_fallsBackToStub() {
        stubReply(reflectionClient, "not json at all");

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore());
        assertFalse(r.getNeedsRewrite());
    }

    /**
     * 回归守卫:FallbackChatModel 在所有候选都失败后会抛 FallbackException(RuntimeException 子类)。
     * LlmReflectionStrategy 的 catch (Exception) 必须仍然兜住,返回 totalScore=8.0 / needsRewrite=false
     * 的 stub 结果 —— 此处用同样继承自 RuntimeException 的异常模拟"所有候选模型已耗尽"场景。
     */
    @Test
    void evaluate_llmThrowsFallbackExhausted_fallsBackToStub() {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(reflectionClient.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("simulated all candidates exhausted"));

        ReflectionResult r = strategy.evaluate(buildInput());

        assertEquals(8.0, r.getTotalScore(),
                "fallback exhausted exception must trigger stub passthrough score");
        assertFalse(r.getNeedsRewrite(),
                "fallback exhausted exception must trigger needsRewrite=false");
    }

    @Test
    void strategyName_isLlm() {
        assertEquals("llm", strategy.strategyName());
    }

    private void stubReply(ChatClient client, String text) {
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec callSpec = mock(ChatClient.CallResponseSpec.class);
        ChatResponse chatResp = mock(ChatResponse.class);
        Generation gen = mock(Generation.class);
        AssistantMessage msg = new AssistantMessage(text);

        when(client.prompt(anyString())).thenReturn(spec);
        when(spec.call()).thenReturn(callSpec);
        when(callSpec.chatResponse()).thenReturn(chatResp);
        when(chatResp.getResult()).thenReturn(gen);
        when(gen.getOutput()).thenReturn(msg);
    }

    private ReflectionInput buildInput() {
        ReflectionInput input = new ReflectionInput();
        input.setUserQuery("怎么退货");
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1("退货政策");
        c.setMetadata(m);
        c.setContent("7天无理由退货");
        input.setRagContext(List.of(c));
        input.setDraftAnswer("您可以 7 天内联系客服退货。");
        return input;
    }
}
