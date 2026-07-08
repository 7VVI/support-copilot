package com.hmoob.supportcopilot.graph.config;

import cn.hutool.core.util.ObjectUtil;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.state.StateValueReader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Graph 执行入口:接收 {@link IntentRecognizeBO},驱动 CompiledGraph 跑完
 * LoadHistory → Intent → QueryRewrite → ParallelRetrieval → GenerateDraft → Reflect → Finalize,
 * 产出 {@link IntentMatchVO}。
 *
 * <p>历史轮次的持久化由 {@link org.springframework.ai.chat.memory.ChatMemory} 在
 * GenerateDraft 节点内通过 {@code MessageChatMemoryAdvisor} 自动管理,
 * ChatRunner 不再显式 trackUser/trackAssistant。</p>
 *
 * <p>任何异常都兜底成 OOD VO,保证调用方拿到的始终是非空结果。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatRunner {

    private final CompiledGraph chatCompiledGraph;

    /**
     * 执行 chat graph。
     *
     * @param bo 输入请求(sessionId + query)
     * @return 非空 VO;异常时返回 OOD VO 兜底
     */
    public IntentMatchVO run(IntentRecognizeBO bo) {
        Map<String, Object> initialState = new HashMap<>();
        initialState.put(StateKeys.SESSION_ID, bo.getSessionId());
        initialState.put(StateKeys.USER_QUERY, bo.getQuery());

        try {
            Optional<OverAllState> result = chatCompiledGraph.invoke(initialState);
            OverAllState finalState = result.orElseThrow(() ->
                    new IllegalStateException("Graph returned empty state"));
            return buildVO(finalState);
        } catch (Exception e) {
            log.error("Graph execution failed, query={}", bo.getQuery(), e);
            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.OOD);
            vo.setReply("抱歉,服务暂不可用:" + e.getMessage());
            vo.setNeedUserResponse(false);
            return vo;
        }
    }

    private IntentMatchVO buildVO(OverAllState state) {
        IntentMatchVO vo = new IntentMatchVO();
        vo.setReply(StateValueReader.get(state, StateKeys.FINAL_ANSWER, ""));
        vo.setFinalLayer(StateValueReader.get(state, StateKeys.FINAL_LAYER, LayerEnum.OOD));
        vo.setNeedUserResponse(StateValueReader.get(state, StateKeys.NEED_USER_RESPONSE, false));

        IntentMatchVO intent = StateValueReader.get(state, StateKeys.INTENT_RESULT);
        if (ObjectUtil.isNotNull(intent)) {
            vo.setIntentId(intent.getIntentId());
            vo.setConfidence(intent.getConfidence());
            vo.setDomain(intent.getDomain());
            vo.setSlots(intent.getSlots());
        }
        return vo;
    }
}
