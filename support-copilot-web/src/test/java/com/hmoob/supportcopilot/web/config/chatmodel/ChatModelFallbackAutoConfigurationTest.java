package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ChatModelFallbackAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ChatModelFallbackAutoConfiguration.class))
            .withUserConfiguration(MockPrimaryChatModelConfig.class)
            .withPropertyValues(
                    "agent.chat-model.fallback.enabled=true",
                    "agent.chat-model.fallback.retry.max-attempts=2",
                    "agent.chat-model.fallback.chains.qwen-max[0].provider=dashscope",
                    "agent.chat-model.fallback.chains.qwen-max[0].model=qwen-max",
                    "agent.chat-model.fallback.chains.qwen-max[1].provider=dashscope",
                    "agent.chat-model.fallback.chains.qwen-max[1].model=qwen-plus"
                    // 不配 openai-compat.api-key,验证自动剔除
            );

    @Test
    void primary_bean_is_FallbackChatModel() {
        runner.run(ctx -> {
            // The mock (DashScope stand-in) + our @Primary fallbackChatModel both exist.
            // hasSingleBean would fail (2 defs); the load-bearing assertion is that
            // getBean(ChatModel.class) returns the @Primary FallbackChatModel.
            String[] names = ctx.getBeanNamesForType(ChatModel.class);
            assertThat(names).contains("fallbackChatModel", "chatModel");
            ChatModel m = ctx.getBean(ChatModel.class);
            assertThat(m).isInstanceOf(FallbackChatModel.class);
        });
    }

    @Test
    void disabled_does_not_create_fallback_bean() {
        runner.withPropertyValues("agent.chat-model.fallback.enabled=false").run(ctx -> {
            // With fallback disabled, only the mock ChatModel bean exists.
            assertThat(ctx).hasSingleBean(ChatModel.class);
            assertThat(ctx.getBean(ChatModel.class)).isNotInstanceOf(FallbackChatModel.class);
        });
    }

    @Test
    void empty_chain_for_primary_default_fails_startup() {
        runner.withPropertyValues(
                "agent.chat-model.fallback.chains.qwen-max="
        ).run(ctx -> {
            assertThat(ctx).hasFailed();
        });
    }

    @Configuration
    static class MockPrimaryChatModelConfig {
        @Bean
        ChatModel chatModel() {
            return mock(ChatModel.class);
        }
    }
}
