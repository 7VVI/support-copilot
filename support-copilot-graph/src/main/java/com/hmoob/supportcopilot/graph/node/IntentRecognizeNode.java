package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.intent.IntentRecognitionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class IntentRecognizeNode implements NodeAction {

    private final IntentRecognitionService intentService;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId(acc.getSessionId());
        bo.setQuery(acc.getUserQuery());

        IntentMatchVO vo = intentService.recognize(bo);
        log.info("IntentRecognizeNode - query={}, finalLayer={}, intentId={}",
                acc.getUserQuery(), vo.getFinalLayer(), vo.getIntentId());

        Map<String, Object> updates = new HashMap<>();
        updates.put("intentResult", vo);
        if (vo.getReply() != null) {
            updates.put("clarifyQuestion", vo.getReply());
        }
        return updates;
    }
}
