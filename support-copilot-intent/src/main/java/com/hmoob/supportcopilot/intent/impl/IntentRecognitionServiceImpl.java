package com.hmoob.supportcopilot.intent.impl;

import cn.hutool.core.util.ObjectUtil;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.domain.dto.OodVO;
import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.DialogStateEnum;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.IntentRecognitionService;
import com.hmoob.supportcopilot.intent.config.IntentLayerProperties;
import com.hmoob.supportcopilot.intent.l1.L1RuleMatcher;
import com.hmoob.supportcopilot.intent.l2.L2VectorRetriever;
import com.hmoob.supportcopilot.intent.l2.VectorRetrievalResult;
import com.hmoob.supportcopilot.intent.l3.L3LlmClassifier;
import com.hmoob.supportcopilot.intent.l4.DialogStateStore;
import com.hmoob.supportcopilot.intent.l4.L4ClarificationHandler;
import com.hmoob.supportcopilot.intent.ood.OodHandler;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 意图识别编排实现:依次走 L1 规则 -> L2 向量 -> L3 LLM -> L4 澄清 / OOD。
 *
 * <p>刻意不标注 {@code @Service}(同 L3LlmClassifier),避免在 M2 阶段
 * 触发 Spring 装配失败;由 Graph(M4)或测试方显式构造。</p>
 */
@Slf4j
public class IntentRecognitionServiceImpl implements IntentRecognitionService {

    private final L1RuleMatcher l1;
    private final L2VectorRetriever l2;
    private final L3LlmClassifier l3;
    private final L4ClarificationHandler l4;
    private final OodHandler ood;
    private final DialogStateStore stateStore;
    private final IntentLayerProperties layerProps;

    public IntentRecognitionServiceImpl(L1RuleMatcher l1,
                                        L2VectorRetriever l2,
                                        L3LlmClassifier l3,
                                        L4ClarificationHandler l4,
                                        OodHandler ood,
                                        DialogStateStore stateStore,
                                        IntentLayerProperties layerProps) {
        if (cn.hutool.core.util.ObjectUtil.isNull(layerProps) || !layerProps.isAtLeastOneLayerEnabled()) {
            throw new IllegalStateException(
                    "agent.intent.layer: at least one of l1/l2/l3 must be enabled");
        }
        this.l1 = l1;
        this.l2 = l2;
        this.l3 = l3;
        this.l4 = l4;
        this.ood = ood;
        this.stateStore = stateStore;
        this.layerProps = layerProps;
    }

    @Override
    public IntentMatchVO recognize(IntentRecognizeBO bo) {
        String sessionId = bo.getSessionId();
        String query = bo.getQuery();

        DialogState state = stateStore.getOrCreate(sessionId);
        if (state.getCurrentState() == DialogStateEnum.AWAITING_CLARIFY) {
            IntentMatchVO r = l4.handleUserResponse(sessionId, query);
            if (ObjectUtil.isNotNull(r.getReply()) && r.getReply().startsWith("TOPIC_SHIFT:")) {
                String newQuery = r.getReply().substring("TOPIC_SHIFT:".length());
                log.info("Topic shift detected, re-run pipeline, sessionId={}", sessionId);
                return runCascade(sessionId, newQuery);
            }
            return r;
        }

        return runCascade(sessionId, query);
    }

    private IntentMatchVO runCascade(String sessionId, String query) {
        // L1:规则匹配(可关)。关掉则跳过,直接进 L2。
        if (layerProps.isL1Enabled()) {
            L1RuleMatcher.MatchResult l1r = l1.match(query);
            if (l1r.hit()) {
                return finalizeVO(l1r.getFinalLayer(), l1r.getIntentId(),
                        l1r.getConfidence(), new HashMap<>(),
                        "OK,正在为您处理。", false);
            }
        } else {
            log.info("L1 disabled (agent.intent.layer.l1.enabled=false), skip rule matching");
        }

        // L2:向量检索(可关)。关掉则丢失 HIGH 直答 + LOW OOD 拦截,降级到 L3 无候选。
        VectorRetrievalResult l2r;
        if (layerProps.isL2Enabled()) {
            l2r = l2.retrieve(query);
            if (l2r.getVerdict() == VectorRetrievalResult.Verdict.HIGH) {
                return finalizeVO(l2r.getFinalLayer(), l2r.getIntentId(),
                        l2r.getSimilarity(), new HashMap<>(),
                        "OK,正在为您处理。", false);
            }
            if (l2r.getVerdict() == VectorRetrievalResult.Verdict.LOW) {
                OodVO oodVo = ood.handle(query, "l2_low_similarity", sessionId);
                return finalizeVO(LayerEnum.OOD, null, 0.0, new HashMap<>(),
                        oodVo.getReply(), false);
            }
        } else {
            log.info("L2 disabled (agent.intent.layer.l2.enabled=false), skip vector retrieval");
            l2r = VectorRetrievalResult.builder()
                    .verdict(VectorRetrievalResult.Verdict.MIDDLE)
                    .intentId(null)
                    .similarity(0.0)
                    .build();
        }

        // L3:LLM 分类(可关)。关掉则直接走 L4 澄清(与现有 exception 路径对称)。
        if (!layerProps.isL3Enabled()) {
            log.info("L3 disabled (agent.intent.layer.l3.enabled=false), fall back to L4 clarify");
            return l4.enterClarify(sessionId, l2r.getIntentId(), l2r.getSimilarity(), new HashMap<>());
        }

        L3LlmClassifier.ClassifyResult l3r;
        try {
            List<String> candidates = l2r.getIntentId() != null
                    ? List.of(l2r.getIntentId())
                    : List.of();
            l3r = l3.classify(query, candidates, sessionId);
        } catch (Exception e) {
            log.warn("L3 skipped due to error, falling back to L4: {}", e.getMessage());
            return l4.enterClarify(sessionId, l2r.getIntentId(), l2r.getSimilarity(), new HashMap<>());
        }

        if (!Boolean.TRUE.equals(l3r.getIsInDomain())) {
            OodVO oodVo = ood.handle(query, "l3_out_of_domain", sessionId);
            return finalizeVO(LayerEnum.OOD, null, l3r.getConfidence(),
                    new HashMap<>(), oodVo.getReply(), false);
        }
        if (l3.isConfident(l3r)) {
            Map<String, String> slots = l3r.getSlots() != null ? l3r.getSlots() : new HashMap<>();
            return finalizeVO(l3r.getFinalLayer(), l3r.getIntentId(),
                    l3r.getConfidence(), slots,
                    "OK,正在为您处理。", false);
        }

        Map<String, String> slots = l3r.getSlots() != null ? l3r.getSlots() : new HashMap<>();
        return l4.enterClarify(sessionId, l3r.getIntentId(), l3r.getConfidence(), slots);
    }

    private IntentMatchVO finalizeVO(LayerEnum layer,
                                     String intentId,
                                     Double confidence,
                                     Map<String, String> slots,
                                     String reply,
                                     Boolean needUserResponse) {
        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(layer);
        vo.setIntentId(intentId);
        vo.setConfidence(confidence);
        vo.setSlots(slots);
        vo.setReply(reply);
        vo.setNeedUserResponse(needUserResponse);
        log.info("Finalize, layer={}, intent={}, confidence={}", layer, intentId, confidence);
        return vo;
    }
}
