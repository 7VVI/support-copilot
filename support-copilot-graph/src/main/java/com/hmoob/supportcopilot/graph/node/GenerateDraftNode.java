package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.draft.DraftInput;
import com.hmoob.supportcopilot.graph.draft.DraftStrategy;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.state.StateValueReader;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class GenerateDraftNode implements NodeAction {

    private final DraftStrategy draftStrategy;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) && intent.getDomain() != null
                ? intent.getDomain() : BusinessDomainEnum.AFTERSALES;

        DraftInput input = new DraftInput();
        input.setUserQuery(acc.getUserQuery());
        input.setSessionId(acc.getSessionId());
        input.setRagContext(acc.getRagContext());
        input.setWebContext(acc.getWebContext());
        input.setDomain(domain);
        input.setPreviousDraft(StateValueReader.get(state, StateKeys.DRAFT_ANSWER, ""));
        input.setReflectionFeedback(StateValueReader.get(state, StateKeys.REFLECTION_FEEDBACK, ""));

        Integer currentRetry = StateValueReader.get(state, StateKeys.RETRY_COUNT, 0);

        log.info("GenerateDraftNode START - sessionId={}, userQuery={}, domain={}, ragSize={}, webSize={}, hasPreviousDraft={}",
                acc.getSessionId(), acc.getUserQuery(), domain,
                cn.hutool.core.collection.CollUtil.isEmpty(acc.getRagContext()) ? 0 : acc.getRagContext().size(),
                cn.hutool.core.collection.CollUtil.isEmpty(acc.getWebContext()) ? 0 : acc.getWebContext().size(),
                StrUtil.isNotBlank(input.getPreviousDraft()));

        String draft = draftStrategy.generate(input);
        log.info("GenerateDraftNode - strategy={}, domain={}, feedback_present={}, retry={}, draft_len={}",
                draftStrategy.strategyName(), domain,
                StrUtil.isNotBlank(input.getReflectionFeedback()),
                currentRetry, draft == null ? 0 : draft.length());

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.DRAFT_ANSWER, draft);
        updates.put(StateKeys.RETRY_COUNT, currentRetry + 1);
        ChatEventBridge.emit("draft", Map.of(
                "content", draft,
                "complete", true,
                "retryCount", currentRetry
        ));
        return updates;
    }
}
