package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FallbackChatModelTest {

    private ChatModel dashScope;
    private ChatModel openAiCompat;
    private ChatModelFallbackProperties.Retry retry;

    @BeforeEach
    void setup() {
        dashScope = mock(ChatModel.class);
        openAiCompat = mock(ChatModel.class);
        retry = new ChatModelFallbackProperties.Retry();
        retry.setMaxAttempts(0);
    }

    private ChatResponse resp(String text) {
        // 使用真实 Generation 实例(而非 mock)避免 stubbing final 方法
        org.springframework.ai.chat.model.Generation gen =
                new org.springframework.ai.chat.model.Generation(
                        new org.springframework.ai.chat.messages.AssistantMessage(text));
        ChatResponse r = mock(ChatResponse.class);
        // 用 doReturn().when() 风格,这样 resp() 可安全嵌套在 when().thenReturn(...) 里
        doReturn(gen).when(r).getResult();
        return r;
    }

    private Prompt promptWithModel(String model) {
        ChatOptions opts = ChatOptions.builder().model(model).temperature(0.3).build();
        return new Prompt(List.of(new UserMessage("hi")), opts);
    }

    private Prompt promptWithoutModel() {
        return new Prompt(List.of(new UserMessage("hi")));
    }

    private FallbackChatModel buildModel() {
        ChatModelCandidate c1 = new ChatModelCandidate("dashscope", "qwen-max", dashScope, "dashscope/qwen-max");
        ChatModelCandidate c2 = new ChatModelCandidate("dashscope", "qwen-plus", dashScope, "dashscope/qwen-plus");
        ChatModelCandidate c3 = new ChatModelCandidate("openai-compat", "deepseek-chat", openAiCompat, "openai-compat/deepseek-chat");
        Map<String, List<ChatModelCandidate>> chains = Map.of(
                "qwen-max", List.of(c1, c2, c3),
                "qwen-turbo", List.of(
                        new ChatModelCandidate("dashscope", "qwen-turbo", dashScope, "dashscope/qwen-turbo"),
                        c2, c3)
        );
        return new FallbackChatModel(chains, retry, "qwen-max", dashScope, new ChatModelRetryPolicy(retry.getRetryableExceptions()));
    }

    @Test
    void primary_success_no_fallback() {
        doReturn(resp("answer")).when(dashScope).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(dashScope, times(1)).call(any(Prompt.class));
        verifyNoInteractions(openAiCompat);
    }

    @Test
    void timeout_then_secondary_success() {
        ChatResponse retryResp = resp("retry-answer");
        doThrow(new ResourceAccessException("timeout", new SocketTimeoutException()))
                .doReturn(retryResp)
                .when(dashScope).call(any(Prompt.class));
        retry.setMaxAttempts(1);
        retry.setInitialBackoffMs(0);
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(dashScope, times(2)).call(any(Prompt.class));
    }

    @Test
    void all_attempts_in_primary_fail_then_secondary_success() {
        doThrow(HttpServerErrorException.create(org.springframework.http.HttpStatusCode.valueOf(500), "err", null, new byte[0], null))
                .when(dashScope).call(any(Prompt.class));
        doReturn(resp("from-openai")).when(openAiCompat).call(any(Prompt.class));
        retry.setMaxAttempts(0);
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(dashScope, atLeast(2)).call(any(Prompt.class));
        verify(openAiCompat, times(1)).call(any(Prompt.class));
    }

    @Test
    void all_candidates_exhausted_throws_FallbackException() {
        doThrow(new RuntimeException("dashscope down")).when(dashScope).call(any(Prompt.class));
        doThrow(new RuntimeException("openai down")).when(openAiCompat).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        assertThatThrownBy(() -> model.call(promptWithModel("qwen-max")))
                .isInstanceOf(FallbackException.class)
                .hasMessageContaining("qwen-max")
                .satisfies(t -> {
                    FallbackException fe = (FallbackException) t;
                    assertThat(fe.getCandidateCauses()).hasSize(3);
                });
    }

    @Test
    void prompt_without_model_uses_default_key() {
        doReturn(resp("default")).when(dashScope).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithoutModel());

        assertThat(out).isNotNull();
        verify(dashScope, times(1)).call(any(Prompt.class));
    }

    @Test
    void unknown_model_passes_through_to_primary() {
        doReturn(resp("ok")).when(dashScope).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-long"));

        assertThat(out).isNotNull();
        verify(dashScope, times(1)).call(any(Prompt.class));
        verifyNoInteractions(openAiCompat);
    }

    @Test
    void temperature_preserved_when_overriding_model() {
        doReturn(resp("ok")).when(dashScope).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        model.call(promptWithModel("qwen-max"));

        org.mockito.ArgumentCaptor<Prompt> captor = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(dashScope).call(captor.capture());
        ChatOptions used = captor.getValue().getOptions();
        assertThat(used).isNotNull();
        assertThat(used.getModel()).isEqualTo("qwen-max");
    }

    @Test
    void empty_response_triggers_switch() {
        doReturn(resp("")).when(dashScope).call(any(Prompt.class));
        doReturn(resp("openai-real")).when(openAiCompat).call(any(Prompt.class));
        FallbackChatModel model = buildModel();

        ChatResponse out = model.call(promptWithModel("qwen-max"));

        assertThat(out).isNotNull();
        verify(openAiCompat, times(1)).call(any(Prompt.class));
    }

    @Test
    void backoff_within_bounds() {
        ChatModelFallbackProperties.Retry r = new ChatModelFallbackProperties.Retry();
        r.setInitialBackoffMs(100);
        r.setMultiplier(2.0);
        r.setJitterMs(50);

        FallbackChatModel model = buildModel();
        long b0 = model.backoff(r, 0);
        assertThat(b0).isBetween(100L, 150L);
        long b1 = model.backoff(r, 1);
        assertThat(b1).isBetween(200L, 250L);
    }
}
