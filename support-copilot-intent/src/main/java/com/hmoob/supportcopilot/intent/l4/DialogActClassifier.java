package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.TopicDecisionEnum;
import lombok.Builder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Set;

@Slf4j
@Component
public class DialogActClassifier {

    /** Public for test override */
    public double shiftThreshold = 2.5;
    public double continuationThreshold = -1.5;

    private static final Set<String> SHIFT_MARKERS = Set.of(
            "算了", "换一个", "换个话题", "不要这个", "另外",
            "对了", "顺便问一下", "我想问", "我换个问题", "不查了",
            // 元问题表达:用户问"刚才问了什么"/"上一个问题是"等,显然不是在答 slot,
            // 必须识别为 SHIFT 重置状态,否则会被判 UNCLEAR 卡在 AWAITING_CLARIFY,
            // 连续 2 次 forceOod 转人工。
            "问了什么", "上一个", "上一次", "上上个", "刚才问", "之前问",
            "之前的问题", "历史对话", "对话历史", "聊天记录", "之前我说"
    );
    private static final Set<String> CONTINUATION_MARKERS = Set.of(
            "那", "呢", "换成", "另一个", "其他的",
            "对", "是的", "嗯", "不是", "不对", "我要的是"
    );

    /** SHIFT 标记权重(单个标记足以触发 SHIFT,需 >= shiftThreshold) */
    private static final double SHIFT_WEIGHT = 3.0;
    /** CONTINUATION 标记权重(单个标记不足以触发,需累积) */
    private static final double CONTINUATION_WEIGHT = 1.0;

    public Decision decide(DialogState state, String userText, float[] currentEmb) {
        int shiftHits = countShiftMarkers(userText);
        int continuationHits = countContinuationMarkers(userText);
        double lexicalScore = shiftHits * SHIFT_WEIGHT - continuationHits * CONTINUATION_WEIGHT;
        double score = lexicalScore;

        TopicDecisionEnum decision;
        if (score >= shiftThreshold) {
            decision = TopicDecisionEnum.SHIFT;
        } else if (score <= continuationThreshold) {
            decision = TopicDecisionEnum.CONTINUATION;
        } else {
            decision = TopicDecisionEnum.UNCLEAR;
        }

        log.info("DialogAct decided (lexical-only M2), sessionId={}, decision={}, score={}, shiftHits={}, continuationHits={}",
                state.getSessionId(), decision.getCode(), score, shiftHits, continuationHits);

        return Decision.builder()
                .decision(decision)
                .fusionScore(score)
                .lexicalScore(lexicalScore)
                .build();
    }

    private int countShiftMarkers(String text) {
        int hits = 0;
        for (String kw : SHIFT_MARKERS) {
            if (text.contains(kw)) {
                hits += 1;
            }
        }
        return hits;
    }

    private int countContinuationMarkers(String text) {
        int hits = 0;
        for (String kw : CONTINUATION_MARKERS) {
            if (text.contains(kw)) {
                hits += 1;
            }
        }
        return hits;
    }

    @Data
    @Builder
    public static class Decision {
        private TopicDecisionEnum decision;
        private Double fusionScore;
        private Double lexicalScore;
    }
}
