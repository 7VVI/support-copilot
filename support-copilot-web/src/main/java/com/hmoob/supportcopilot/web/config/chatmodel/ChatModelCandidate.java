package com.hmoob.supportcopilot.web.config.chatmodel;

import org.springframework.ai.chat.model.ChatModel;

/**
 * 降级链中的一个候选项。
 *
 * <p>{@code label} 是 {@code "provider/model"} 形式,用于日志可读性。</p>
 *
 * @param provider  provider 标识,如 "dashscope" / "openai-compat"
 * @param model     实际请求时覆写的 model 名,如 "qwen-max" / "deepseek-chat"
 * @param chatModel 实际 delegate(每个 candidate 可共享同一 ChatModel bean,仅 model 名不同)
 * @param label     日志标签,如 "dashscope/qwen-max"
 */
public record ChatModelCandidate(
        String provider,
        String model,
        ChatModel chatModel,
        String label) {

    public ChatModelCandidate {
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("provider must not be blank");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("model must not be blank");
        }
        if (chatModel == null) {
            throw new IllegalArgumentException("chatModel must not be null");
        }
        if (label == null || label.isBlank()) {
            label = provider + "/" + model;
        }
    }
}
