package com.hmoob.supportcopilot.graph.memory;

import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * ChatMemory 装配。
 *
 * <p>结构:{@link ChatMemoryRepository}(Redis 实现,见 {@link RedisChatMemoryRepository})
 * → {@link MessageWindowChatMemory}(窗口大小可配,默认 50 条 = 25 轮)
 * → {@link MessageChatMemoryAdvisor}(注入到 domain ChatClient)。</p>
 *
 * <p>测试/无 Redis 环境下,{@code RedisChatMemoryRepository} 因 @ConditionalOnProperty 不装配,
 * 这里提供兜底:用 Spring AI 自带的 {@code InMemoryChatMemoryRepository}(若类路径可见)。</p>
 */
@Configuration
public class ChatMemoryConfiguration {

    @Bean
    @ConditionalOnMissingBean(ChatMemoryRepository.class)
    public ChatMemoryRepository inMemoryChatMemoryRepositoryFallback() {
        return new org.springframework.ai.chat.memory.InMemoryChatMemoryRepository();
    }

    @Bean
    public ChatMemory chatMemory(
            ChatMemoryRepository repository,
            @Value("${agent.dialog.memory.max-messages:50}") int maxMessages) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(maxMessages)
                .build();
    }

    /**
     * Dormant:历史上由 domain ChatClient 通过 {@code MessageChatMemoryAdvisor} 自动加载/写回,
     * 但 advisor 会把整个 user prompt(含 RAG chunks + 回答要求)作为 UserMessage 写入 memory,
     * 多轮后造成模式污染(LLM 复读上一轮 assistant)。
     *
     * <p>现已改由 {@link com.hmoob.supportcopilot.graph.node.LoadHistoryNode} 读、
     * {@link com.hmoob.supportcopilot.graph.node.FinalizeNode} 写,memory 里只存
     * (UserMessage=原始 query, AssistantMessage=最终 reply) 两条/轮。</p>
     *
     * <p>Bean 保留以避免破坏其他潜在注入点;若确认无其他引用,后续可删除。</p>
     */
    @Bean
    public MessageChatMemoryAdvisor messageChatMemoryAdvisor(ChatMemory chatMemory) {
        return MessageChatMemoryAdvisor.builder(chatMemory).build();
    }
}
