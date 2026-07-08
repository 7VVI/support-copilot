package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import com.hmoob.supportcopilot.reflection.ReflectionInput;
import com.hmoob.supportcopilot.reflection.ReflectionStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class ReflectNode implements NodeAction {

    private final ReflectionStrategy strategy;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        ReflectionInput input = new ReflectionInput();
        input.setUserQuery(acc.getUserQuery());
        input.setRagContext(acc.getRagContext());
        input.setDraftAnswer(acc.getDraftAnswer());

        ReflectionResult result;
        try {
            result = strategy.evaluate(input);
        } catch (Exception e) {
            log.error("Reflection failed, defaulting to pass-through", e);
            result = new ReflectionResult();
            result.setTotalScore(8.0);
            result.setNeedsRewrite(false);
            result.setFeedback("(reflection failed, passthrough)");
        }

        log.info("ReflectNode[{}] - score={}, needsRewrite={}",
                strategy.strategyName(), result.getTotalScore(), result.getNeedsRewrite());

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.REFLECTION_SCORE, result.getTotalScore());
        updates.put(StateKeys.REFLECTION_FEEDBACK, result.getFeedback());
        updates.put(StateKeys.REFLECTION_NEEDS_REWRITE, result.getNeedsRewrite());
        Integer retryCount = state.value(StateKeys.RETRY_COUNT, 0);
        java.util.Map<String, Object> reflectPayload = new HashMap<>();
        reflectPayload.put("score", result.getTotalScore());
        reflectPayload.put("needsRewrite", result.getNeedsRewrite() != null ? result.getNeedsRewrite() : false);
        reflectPayload.put("feedback", result.getFeedback() != null ? result.getFeedback() : "");
        reflectPayload.put("retryCount", retryCount);
        ChatEventBridge.emit("reflect", reflectPayload);
        return updates;
    }
}
