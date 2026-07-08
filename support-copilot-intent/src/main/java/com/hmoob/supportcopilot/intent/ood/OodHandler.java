package com.hmoob.supportcopilot.intent.ood;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.common.config.BrandProperties;
import com.hmoob.supportcopilot.domain.dto.OodVO;
import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * OOD 处理器:对级联未命中的 query 做细分类回复。
 *
 * <p>使用 {@code chatClientOod} Bean(有专属 system prompt,描述助手身份与能力范围),
 * 因此这里只构造 user prompt(用户输入 + 当前已识别的 intent 名清单 + 最近对话)。</p>
 *
 * <p><b>历史可见性:</b>注入 {@link ChatMemory},把最近几轮 user/assistant 文本拼成
 * "【最近对话】" 段前置到 user prompt。让 OOD LLM 能回答"上上上个问题是什么"这类
 * meta 提问,以及延续上下文(如"再来一个例子")。</p>
 *
 * <p>三分类:greeting / risk / ood,详见 ChatClientConfiguration.buildOodPrompt()。
 * 无 ChatClient(测试/未配 api-key)或异常时,回退到模板回复,保持可用。</p>
 */
@Slf4j
@Component
public class OodHandler {

    /** OOD prompt 已有 system 段+intent 清单,这里只取最近 4 条(2 轮)避免顶爆 token。 */
    private static final int RECENT_CONTEXT_MESSAGES = 4;
    private static final int ASSISTANT_TRUNCATE = 160;

    private final IntentCatalogLoader catalogLoader;
    private final ObjectProvider<ChatClient> chatClientProvider;
    private final ObjectProvider<ChatMemory> chatMemoryProvider;
    private final BrandProperties brand;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OodHandler(
            IntentCatalogLoader catalogLoader,
            @Qualifier("chatClientOod") ObjectProvider<ChatClient> chatClientProvider,
            ObjectProvider<ChatMemory> chatMemoryProvider,
            BrandProperties brand) {
        this.catalogLoader = catalogLoader;
        this.chatClientProvider = chatClientProvider;
        this.chatMemoryProvider = chatMemoryProvider;
        this.brand = brand;
    }

    public OodVO handle(String query, String reason) {
        return handle(query, reason, null);
    }

    /**
     * @param sessionId 用于从 ChatMemory 拉最近对话;null/空时跳过历史拼装。
     */
    public OodVO handle(String query, String reason, String sessionId) {
        List<Intent> all = catalogLoader.getIntentList();
        String supported = CollUtil.isEmpty(all)
                ? "暂无"
                : all.stream().map(Intent::getName).collect(Collectors.joining("、"));

        ChatClient chatClient = chatClientProvider == null ? null : chatClientProvider.getIfAvailable();
        if (StrUtil.isBlank(query) || chatClient == null) {
            return fallbackTemplate(reason);
        }

        try {
            String userPrompt = buildUserPrompt(query, supported, sessionId);
            String content = chatClient.prompt()
                    .user(userPrompt)
                    .call()
                    .chatResponse()
                    .getResult()
                    .getOutput()
                    .getText();
            return parseLlmReply(content, reason);
        } catch (Exception e) {
            log.warn("OOD LLM classify failed, fallback to template, query={}, err={}", query, e.getMessage());
            return fallbackTemplate(reason);
        }
    }

    /** User prompt —— system prompt(角色/能力/分类规则)由 chatClientOod 的 defaultSystem 提供。 */
    private String buildUserPrompt(String query, String supported, String sessionId) {
        StringBuilder sb = new StringBuilder();
        String recent = buildRecentContext(sessionId);
        if (StrUtil.isNotBlank(recent)) {
            sb.append("【最近对话】(用户可能在指代或延续历史,优先按此理解)\n")
              .append(recent).append("\n\n");
        }
        sb.append("当前已识别的 intent 名清单(供你判断 ood 分支引导时参考):")
          .append(supported).append("\n\n")
          .append("用户输入: ").append(query);
        return sb.toString();
    }

    /**
     * 拉最近 N 条 USER/ASSISTANT 文本,格式化为 "用户:...\n客服:..." 行。
     * 助手文本过长则截断。无 sessionId 或无 memory 时返回空串。
     */
    private String buildRecentContext(String sessionId) {
        if (chatMemoryProvider == null || StrUtil.isBlank(sessionId)) {
            return "";
        }
        ChatMemory chatMemory = chatMemoryProvider.getIfAvailable();
        if (chatMemory == null) {
            return "";
        }
        try {
            List<Message> all = chatMemory.get(sessionId);
            if (CollUtil.isEmpty(all)) {
                return "";
            }
            int from = Math.max(0, all.size() - RECENT_CONTEXT_MESSAGES);
            List<Message> recent = all.subList(from, all.size());
            StringBuilder sb = new StringBuilder();
            int used = 0;
            for (Message m : recent) {
                MessageType type = m.getMessageType();
                String role;
                if (type == MessageType.USER) {
                    role = "用户";
                } else if (type == MessageType.ASSISTANT) {
                    role = "客服";
                } else {
                    continue;
                }
                String text = m.getText();
                if (StrUtil.isBlank(text)) {
                    continue;
                }
                if (type == MessageType.ASSISTANT && text.length() > ASSISTANT_TRUNCATE) {
                    text = com.hmoob.supportcopilot.common.text.TruncationUtil
                            .truncateAtSentenceBoundary(text, ASSISTANT_TRUNCATE);
                }
                sb.append(role).append(':').append(text).append('\n');
                used++;
            }
            return used > 0 ? sb.toString().trim() : "";
        } catch (Exception e) {
            log.warn("OodHandler - load chat memory failed, skip, err={}", e.getMessage());
            return "";
        }
    }

    private OodVO parseLlmReply(String content, String reason) throws Exception {
        JsonNode node = objectMapper.readTree(content);
        String category = node.path("category").asText("ood");
        String reply = node.path("reply").asText("");
        if (StrUtil.isBlank(reply)) {
            return fallbackTemplate(reason);
        }
        log.info("OOD LLM classified, category={}, reason={}", category, reason);
        return OodVO.of(reply.trim(), reason, category);
    }

    /** 无 ChatClient 时的兜底,用能力描述而非简陋 intent 名清单。 */
    private OodVO fallbackTemplate(String reason) {
        String caps = StrUtil.isNotBlank(brand.getCapabilitiesDescription())
                ? brand.getCapabilitiesDescription() : "售后/技术/产品相关咨询";
        String reply = "抱歉,您的问题超出我当前的支持范围。我目前可以帮您:" + caps + "。请尝试描述上述范围内的需求。";
        return OodVO.of(reply, reason);
    }
}

