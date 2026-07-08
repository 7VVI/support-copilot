package com.hmoob.supportcopilot.reflection;

import cn.hutool.core.collection.CollUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LLM reflection 策略(默认)。调 {@code chatClientReflection} 让 LLM 评审草稿,
 * 输出严格 JSON {totalScore, needsRewrite, feedback}。
 *
 * <p>无 ChatClient 或 LLM/解析异常时,返回固定 8.0 通过(passthrough),不阻塞级联。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy",
        havingValue = "llm", matchIfMissing = true)
public class LlmReflectionStrategy implements ReflectionStrategy {

    private static final double STUB_SCORE = 8.0;
    private final ObjectProvider<ChatClient> reflectionClientProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** score 阈值,>= 此值强制 needsRewrite=false(覆盖 LLM 过度挑刺的倾向)。 */
    private final double passScore;

    public LlmReflectionStrategy(
            @Qualifier("chatClientReflection") ObjectProvider<ChatClient> reflectionClientProvider,
            @org.springframework.beans.factory.annotation.Value("${agent.reflection.pass-score:7.0}") double passScore) {
        this.reflectionClientProvider = reflectionClientProvider;
        this.passScore = passScore;
    }

    @Override
    public ReflectionResult evaluate(ReflectionInput input) {
        ChatClient client = reflectionClientProvider.getIfAvailable();
        if (client == null) {
            return stubPassthrough("no ChatClient");
        }
        try {
            String prompt = buildPrompt(input);
            String content = client.prompt(prompt).call()
                    .chatResponse().getResult().getOutput().getText();
            return parseJson(content);
        } catch (Exception e) {
            log.warn("LlmReflectionStrategy failed, passthrough: {}", e.getMessage());
            return stubPassthrough(e.getMessage());
        }
    }

    private String buildPrompt(ReflectionInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("用户问题:").append(input.getUserQuery()).append("\n\n");

        List<DocChunk> chunks = CollUtil.isEmpty(input.getRagContext())
                ? List.of() : input.getRagContext();
        sb.append("参考信息:\n");
        if (chunks.isEmpty()) {
            sb.append("(无)\n");
        } else {
            for (int i = 0; i < chunks.size(); i++) {
                DocChunk c = chunks.get(i);
                String title = c.getMetadata() != null && c.getMetadata().getTitleH1() != null
                        ? c.getMetadata().getTitleH1() : "";
                sb.append("[").append(i + 1).append("] ").append(title).append(":")
                        .append(c.getContent()).append("\n");
            }
        }
        sb.append("\n待评审草稿:\n").append(input.getDraftAnswer()).append("\n\n");
        sb.append("评分标准(0-10):\n");
        sb.append("- 9-10: 答案准确、信息来自参考、表述清晰、无禁词,完美回答用户问题。\n");
        sb.append("- 7-8: 答案基本准确,小瑕疵(如措辞不够自然),但能解决用户问题。**默认 needsRewrite=false**。\n");
        sb.append("- 5-6: 答案有部分价值,但准确度或完整性明显不足,需要重写。\n");
        sb.append("- 0-4: 答案错、完全没用到参考、出现禁词(知识库/资料/文档/未提供/未包含等)、或直接放弃回答。\n");
        sb.append("\n重要:打分宁宽勿严。只要草稿 (a) 准确回答了用户问题 (b) 没有出现禁词,就给 7+ 分且 needsRewrite=false。\n");
        sb.append("只有真正错误或触发禁词时才 needsRewrite=true。\n\n");
        sb.append("输出严格 JSON:\n");
        sb.append("{\"totalScore\": 0.0~10.0, \"needsRewrite\": true|false, \"feedback\": \"...\"}\n");
        sb.append("只输出 JSON。needsRewrite=true 时 feedback 必须给明确改稿方向。");
        return sb.toString();
    }

    private ReflectionResult parseJson(String content) throws Exception {
        JsonNode node = objectMapper.readTree(content);
        ReflectionResult r = new ReflectionResult();
        double score = node.path("totalScore").asDouble(STUB_SCORE);
        boolean needsRewrite = node.path("needsRewrite").asBoolean(false);
        // 阈值兜底:score >= passScore 时强制 needsRewrite=false。
        // LLM 倾向过度挑刺,即使给了 8 分也会写 needsRewrite=true,导致 draft 反复重写越来越短。
        if (score >= passScore) {
            needsRewrite = false;
        }
        r.setTotalScore(score);
        r.setNeedsRewrite(needsRewrite);
        r.setFeedback(node.path("feedback").asText(""));
        log.info("LlmReflectionStrategy score={}, needsRewrite={}, passScore={}",
                r.getTotalScore(), r.getNeedsRewrite(), passScore);
        return r;
    }

    private ReflectionResult stubPassthrough(String reason) {
        log.info("LlmReflectionStrategy passthrough, reason={}", reason);
        ReflectionResult r = new ReflectionResult();
        r.setTotalScore(STUB_SCORE);
        r.setNeedsRewrite(false);
        r.setFeedback("(reflection passthrough: " + reason + ")");
        return r;
    }

    @Override
    public String strategyName() {
        return "llm";
    }
}
