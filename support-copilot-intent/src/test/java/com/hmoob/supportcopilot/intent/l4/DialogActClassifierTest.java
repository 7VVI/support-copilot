package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.TopicDecisionEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DialogActClassifierTest {

    private DialogActClassifier classifier;

    @BeforeEach
    void setUp() {
        classifier = new DialogActClassifier();
        classifier.shiftThreshold = 2.5;
        classifier.continuationThreshold = -1.5;
    }

    private DialogState stateWithCandidate(String intentId) {
        DialogState s = new DialogState();
        s.setSessionId("s1");
        s.setCandidateIntent(intentId);
        return s;
    }

    @Test
    void decide_topicShiftMarker_returnsShift() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        DialogActClassifier.Decision d = classifier.decide(s, "算了帮我订机票", null);
        assertEquals(TopicDecisionEnum.SHIFT, d.getDecision());
    }

    @Test
    void decide_continuationMarker_returnsContinuation() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        s.getSlotsMissing().add("errorCode");
        DialogActClassifier.Decision d = classifier.decide(s, "那 E102 呢", null);
        assertEquals(TopicDecisionEnum.CONTINUATION, d.getDecision());
    }

    @Test
    void decide_noMarkers_returnsUnclear() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        DialogActClassifier.Decision d = classifier.decide(s, "嗯", null);
        assertEquals(TopicDecisionEnum.UNCLEAR, d.getDecision());
    }

    @Test
    void decide_shiftMarkerStronglyOverrides() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        DialogActClassifier.Decision d = classifier.decide(s, "那算了换个", null);
        assertEquals(TopicDecisionEnum.UNCLEAR, d.getDecision());
    }

    /**
     * 元问题("上上上个问题我问了什么"/"我刚才问了什么"/"上一个问题是啥")必须识别为 SHIFT,
     * 否则会被判 UNCLEAR 卡在 AWAITING_CLARIFY,连续 2 次 forceOod 转人工。
     *
     * <p>用户场景:同一 sessionId 复用时,前一轮 L4 触发 clarify 留下 AWAITING_CLARIFY 状态,
     * 用户接着问元问题应该走 cascade(memory 能答),不应该被当 clarify 回复。</p>
     */
    @Test
    void decide_metaQuestionAboutHistory_returnsShift() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        DialogActClassifier.Decision d = classifier.decide(s, "上上上个问题我问了什么", null);
        assertEquals(TopicDecisionEnum.SHIFT, d.getDecision(),
                "meta question about prior turns must trigger SHIFT to escape AWAITING_CLARIFY");
    }

    @Test
    void decide_whatDidIAskJustNow_returnsShift() {
        DialogState s = stateWithCandidate("intent_aftersales_troubleshoot");
        DialogActClassifier.Decision d = classifier.decide(s, "我刚才问了什么", null);
        assertEquals(TopicDecisionEnum.SHIFT, d.getDecision());
    }
}
