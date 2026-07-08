package com.hmoob.supportcopilot.intent.l3;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * L3 LLM 意图分类器。
 *
 * <p>注意:本类刻意不标注 {@code @Component}。M2 阶段 pom 仅引入 {@code spring-ai-client-chat},
 * 运行期没有可注入的 {@link ChatClient} Bean;若将其注册为 Spring Bean 会导致启动失败。
 * 因此作为普通 POJO 暴露,由调用方(Graph 装配或测试)显式构造。
 * M4 Graph 阶段会通过 {@code @Bean} 方式集中装配。</p>
 *
 * <p><b>历史可见性:</b>注入 {@link ChatMemory},把最近几轮 user/assistant 文本拼成
 * "【最近对话】" 段前置到 prompt。让 LLM 看到 "农机产品呢" 这类指代时能结合上轮
 * (如 "中海达有哪些海洋产品")正确分类,避免低置信度掉进 L4 clarify。</p>
 */
@Slf4j
public class L3LlmClassifier {

    /** L3 prompt 本就紧凑,取最近 6 条(3 轮)足够消解指代且不顶爆 token。 */
    private static final int RECENT_CONTEXT_MESSAGES = 6;
    private static final int ASSISTANT_TRUNCATE = 160;

    private final ChatClient chatClient;
    private final IntentCatalogLoader catalogLoader;
    private final ObjectProvider<ChatMemory> chatMemoryProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 置信度阈值,公开以便测试与外部装配覆盖(M2 不走 Spring 注入)。 */
    public double confidenceThreshold = 0.75;

    public L3LlmClassifier(ChatClient chatClient, IntentCatalogLoader catalogLoader) {
        this(chatClient, catalogLoader, null);
    }

    public L3LlmClassifier(ChatClient chatClient,
                           IntentCatalogLoader catalogLoader,
                           ObjectProvider<ChatMemory> chatMemoryProvider) {
        this.chatClient = chatClient;
        this.catalogLoader = catalogLoader;
        this.chatMemoryProvider = chatMemoryProvider;
    }

    /**
     * 使用 LLM 对用户输入进行意图分类(不带 sessionId,等价于无历史)。
     *
     * @param query              用户输入
     * @param candidateIntentIds 候选意图 ID;为空时使用全量 catalog
     * @return 分类结果(始终非空,失败时返回低置信度默认值)
     */
    public ClassifyResult classify(String query, List<String> candidateIntentIds) {
        return classify(query, candidateIntentIds, null);
    }

    /**
     * 使用 LLM 对用户输入进行意图分类。
     *
     * @param query              用户输入
     * @param candidateIntentIds 候选意图 ID;为空时使用全量 catalog
     * @param sessionId          会话 ID;非空时拉最近对话作为上下文喂给 LLM,
     *                           让指代类 query(如 "农机产品呢")能结合历史正确分类
     * @return 分类结果(始终非空,失败时返回低置信度默认值)
     */
    public ClassifyResult classify(String query, List<String> candidateIntentIds, String sessionId) {
        long start = System.currentTimeMillis();

        if (ObjectUtil.isNull(chatClient)) {
            log.warn("L3 skipped: no ChatClient available");
            return ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .confidence(0.0)
                    .isInDomain(false)
                    .slots(new HashMap<>())
                    .build();
        }

        List<Intent> candidates;
        if (ObjectUtil.isNull(candidateIntentIds) || candidateIntentIds.isEmpty()) {
            candidates = catalogLoader.getIntentList();
        } else {
            candidates = candidateIntentIds.stream()
                    .map(catalogLoader::getIntent)
                    .filter(ObjectUtil::isNotNull)
                    .collect(Collectors.toList());
        }

        String recentContext = buildRecentContext(sessionId);
        String prompt = buildPrompt(query, candidates, recentContext);
        ClassifyResult result;
        try {
            ChatClient.CallResponseSpec callSpec =
                    chatClient.prompt(new Prompt(prompt)).call();
            String content = callSpec.chatResponse().getResult().getOutput().getText();
            result = parseResponse(content);
        } catch (Exception e) {
            log.error("L3 LLM call failed, query={}", query, e);
            result = ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .confidence(0.0)
                    .isInDomain(false)
                    .slots(new HashMap<>())
                    .build();
        }

        long cost = System.currentTimeMillis() - start;
        result.setLatencyMs(cost);
        log.info("L3 classified, query={}, intent={}, confidence={}, hasHistory={}, latencyMs={}",
                query, result.getIntentId(), result.getConfidence(),
                StrUtil.isNotBlank(recentContext), cost);
        return result;
    }

    private String buildPrompt(String query, List<Intent> candidates, String recentContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是意图分类器。已知意图列表:\n");
        for (Intent i : candidates) {
            sb.append(StrUtil.format("- {}:{}. 示例:{}\n",
                    i.getId(), i.getDescription(), i.getExamples()));
        }
        if (StrUtil.isNotBlank(recentContext)) {
            sb.append("\n【最近对话】(用户可能在指代或延续历史,优先按此理解当前输入)\n")
              .append(recentContext).append("\n");
        }
        sb.append("\n用户输入:").append(query).append("\n\n");
        sb.append("输出严格 JSON,字段:\n");
        sb.append("{\n");
        sb.append("  \"top_intent\": \"intent_xxx\",\n");
        sb.append("  \"confidence\": 0.0~1.0,\n");
        sb.append("  \"is_in_domain\": true|false,\n");
        sb.append("  \"extracted_slots\": {\"slot_name\": \"value\"}\n");
        sb.append("}\n");
        sb.append("只输出 JSON,不要任何额外文字。");
        return sb.toString();
    }

    /**
     * 拉最近 N 条 USER/ASSISTANT 文本,格式化为 "用户:...\n客服:..." 行。
     * 助手文本过长则截断。无 sessionId / 无 memory / 无历史时返回空串。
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
            log.warn("L3 - load chat memory failed, skip, err={}", e.getMessage());
            return "";
        }
    }

    private ClassifyResult parseResponse(String resp) {
        try {
            JsonNode node = objectMapper.readTree(resp);
            String intentId = node.path("top_intent").asText(null);
            double conf = node.path("confidence").asDouble(0.0);
            boolean inDomain = node.path("is_in_domain").asBoolean(true);

            Map<String, String> slots = new HashMap<>();
            JsonNode slotNode = node.path("extracted_slots");
            if (ObjectUtil.isNotNull(slotNode) && slotNode.isObject()) {
                slotNode.fields().forEachRemaining(e ->
                        slots.put(e.getKey(), e.getValue().asText()));
            }

            return ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .intentId(StrUtil.isBlank(intentId) ? null : intentId)
                    .confidence(conf)
                    .isInDomain(inDomain)
                    .slots(slots)
                    .build();
        } catch (Exception e) {
            log.error("L3 parse failed, raw={}", resp, e);
            return ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .confidence(0.0)
                    .isInDomain(false)
                    .slots(new HashMap<>())
                    .build();
        }
    }

    public boolean isConfident(ClassifyResult r) {
        if (ObjectUtil.isNull(r) || ObjectUtil.isNull(r.getConfidence())) {
            return false;
        }
        return r.getConfidence() >= confidenceThreshold;
    }

    @Data
    @Builder
    public static class ClassifyResult {
        private LayerEnum finalLayer;
        private String intentId;
        private Double confidence;
        private Boolean isInDomain;
        private Map<String, String> slots;
        private long latencyMs;
    }
}
