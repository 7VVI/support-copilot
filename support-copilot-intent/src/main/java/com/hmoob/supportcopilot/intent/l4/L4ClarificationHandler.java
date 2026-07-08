package com.hmoob.supportcopilot.intent.l4;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.domain.entity.SlotDefinition;
import com.hmoob.supportcopilot.domain.enums.DialogActEnum;
import com.hmoob.supportcopilot.domain.enums.DialogStateEnum;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.domain.enums.TopicDecisionEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class L4ClarificationHandler {

    private final DialogStateStore stateStore;
    private final DialogActClassifier dialogActClassifier;
    private final SlotMerger slotMerger;
    private final IntentCatalogLoader catalogLoader;

    /** Public for test override */
    public Integer maxRounds = 2;

    public IntentMatchVO enterClarify(String sessionId,
                                      String candidateIntent,
                                      Double confidence,
                                      Map<String, String> slotsAlreadyFilled) {
        DialogState state = stateStore.getOrCreate(sessionId);
        state.setCurrentState(DialogStateEnum.AWAITING_CLARIFY);
        state.setCandidateIntent(candidateIntent);
        state.setCandidateConfidence(confidence);
        state.getSlotsFilled().putAll(slotsAlreadyFilled);
        state.setSlotsMissing(computeMissingSlots(candidateIntent, slotsAlreadyFilled));

        return buildAskReply(state);
    }

    public IntentMatchVO handleUserResponse(String sessionId, String userText) {
        DialogState state = stateStore.getOrCreate(sessionId);

        if (ObjectUtil.isNotNull(maxRounds) && state.getClarifyRound() >= maxRounds) {
            return forceOod(state, "max_clarify_rounds_exceeded");
        }
        if (state.getUnclearStreak() >= 2) {
            return forceOod(state, "unclear_streak_exceeded");
        }

        DialogActClassifier.Decision decision = dialogActClassifier.decide(state, userText, null);
        state.getRecentUserTurns().add(userText);

        if (decision.getDecision() == TopicDecisionEnum.SHIFT) {
            state.setCurrentState(DialogStateEnum.INIT);
            state.setCandidateIntent(null);
            state.setCandidateConfidence(null);
            state.getSlotsFilled().clear();
            state.getSlotsMissing().clear();
            state.setClarifyRound(0);
            state.resetUnclearStreak();
            stateStore.save(state);

            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setTopicShift(true);
            vo.setNeedUserResponse(false);
            vo.setReply("TOPIC_SHIFT:" + userText);
            return vo;
        }

        if (decision.getDecision() == TopicDecisionEnum.UNCLEAR) {
            state.incrementUnclearStreak();
            state.incrementClarifyRound();
            stateStore.save(state);

            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setNeedUserResponse(true);
            vo.setReply("抱歉没理解您的意思,您是想继续问【"
                    + intentNameSafely(state.getCandidateIntent()) + "】,还是有其他问题?");
            return vo;
        }

        // CONTINUATION
        state.incrementClarifyRound();
        state.resetUnclearStreak();
        slotMerger.merge(state, DialogActEnum.ANSWER_SLOT, Map.of());

        if (CollUtil.isEmpty(state.getSlotsMissing())) {
            state.setCurrentState(DialogStateEnum.CONFIRMED);
            stateStore.save(state);
            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setIntentId(state.getCandidateIntent());
            vo.setConfidence(state.getCandidateConfidence());
            vo.setSlots(state.getSlotsFilled());
            vo.setNeedUserResponse(false);
            vo.setReply("OK,正在为您处理。");
            return vo;
        }

        stateStore.save(state);
        return buildAskReply(state);
    }

    private IntentMatchVO buildAskReply(DialogState state) {
        String missingSlot = CollUtil.isEmpty(state.getSlotsMissing())
                ? null : state.getSlotsMissing().get(0);
        Intent intent = catalogLoader.getIntent(state.getCandidateIntent());
        String question = "请问需要补充什么信息?";
        if (ObjectUtil.isNotNull(intent) && CollUtil.isNotEmpty(intent.getRequiredSlots())) {
            for (SlotDefinition sd : intent.getRequiredSlots()) {
                if (sd.getName().equals(missingSlot)) {
                    question = sd.getClarifyingQuestion();
                    break;
                }
            }
        }
        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(LayerEnum.L4_CLARIFY);
        vo.setIntentId(state.getCandidateIntent());
        vo.setConfidence(state.getCandidateConfidence());
        vo.setReply(question);
        vo.setNeedUserResponse(true);
        return vo;
    }

    private List<String> computeMissingSlots(String intentId, Map<String, String> filled) {
        Intent intent = catalogLoader.getIntent(intentId);
        if (ObjectUtil.isNull(intent) || CollUtil.isEmpty(intent.getRequiredSlots())) {
            return new ArrayList<>();
        }
        return intent.getRequiredSlots().stream()
                .map(SlotDefinition::getName)
                .filter(name -> !filled.containsKey(name))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private String intentNameSafely(String intentId) {
        Intent i = catalogLoader.getIntent(intentId);
        return ObjectUtil.isNotNull(i) ? i.getName() : intentId;
    }

    private IntentMatchVO forceOod(DialogState state, String reason) {
        state.setCurrentState(DialogStateEnum.ABANDONED);
        stateStore.save(state);
        log.warn("Force OOD, sessionId={}, reason={}", state.getSessionId(), reason);

        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(LayerEnum.OOD);
        vo.setReply("抱歉,我没能理解您的需求,已为您转交人工。");
        vo.setNeedUserResponse(false);
        return vo;
    }
}
