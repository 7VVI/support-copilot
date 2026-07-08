package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.streaming.ChatEventBridge;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;

import java.util.HashMap;
import java.util.Map;

@Slf4j
public class FinalizeNode implements NodeAction {

    private final ChatMemory chatMemory;

    public FinalizeNode() {
        this(null);
    }

    public FinalizeNode(ChatMemory chatMemory) {
        this.chatMemory = chatMemory;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);
        IntentMatchVO intent = acc.getIntentResult();
        String sessionId = acc.getSessionId();
        String userQuery = acc.getUserQuery();

        log.info("FinalizeNode START - sessionId={}, userQuery={}", sessionId, userQuery);

        Map<String, Object> updates = new HashMap<>();

        String finalReply;
        if (ObjectUtil.isNotNull(intent)) {
            if (intent.getFinalLayer() == LayerEnum.OOD
                    || (intent.getNeedUserResponse() != null && intent.getNeedUserResponse())) {
                finalReply = intent.getReply();
                updates.put("finalAnswer", finalReply);
                updates.put("finalLayer", intent.getFinalLayer());
                updates.put("needUserResponse", intent.getNeedUserResponse());
                persistMemory(sessionId, userQuery, finalReply);
                log.info("FinalizeNode - shortcut to intent reply, layer={}, userQuery_len={}, reply_len={}, reply_preview={}",
                        intent.getFinalLayer(),
                        userQuery != null ? userQuery.length() : 0,
                        finalReply != null ? finalReply.length() : 0,
                        finalReply != null && finalReply.length() > 60 ? finalReply.substring(0, 60) + "..." : finalReply);
                ChatEventBridge.emit("final", new HashMap<>(updates));
                return updates;
            }
        }

        String draft = acc.getDraftAnswer();
        if (StrUtil.isBlank(draft)) {
            draft = "(无内容)";
        }
        finalReply = draft;
        updates.put("finalAnswer", draft);
        // 沿用意图识别的层级(L1_RULE / L2_VECTOR / L3_LLM),不再硬编码为 L3_LLM
        LayerEnum finalLayer = ObjectUtil.isNotNull(intent) && intent.getFinalLayer() != null
                ? intent.getFinalLayer()
                : LayerEnum.L3_LLM;
        updates.put("finalLayer", finalLayer);
        updates.put("needUserResponse", false);

        persistMemory(sessionId, userQuery, finalReply);
        log.info("FinalizeNode - finalized with draft, layer={}, userQuery_len={}, reply_len={}, userQuery_preview={}, reply_preview={}",
                finalLayer,
                userQuery != null ? userQuery.length() : 0,
                draft.length(),
                userQuery != null && userQuery.length() > 60 ? userQuery.substring(0, 60) + "..." : userQuery,
                draft.length() > 60 ? draft.substring(0, 60) + "..." : draft);
        ChatEventBridge.emit("final", new HashMap<>(updates));
        return updates;
    }

    /**
     * 把当前轮的 (原始 query, 最终 reply) 写入 ChatMemory。
     *
     * <p>只写这两条 —— 不写 RAG chunks、不写"回答要求" —— 避免 advisor 时代那种
     * "整坨 user prompt 进 memory"的污染。LLM 下一轮读到的 history 就是干净的对话文本。</p>
     *
     * <p>任何异常都吞掉,只 warn。memory 写失败不应让本次回复失败。</p>
     */
    private void persistMemory(String sessionId, String userQuery, String reply) {
        if (ObjectUtil.isNull(chatMemory) || StrUtil.isBlank(sessionId)) {
            return;
        }
        if (StrUtil.isBlank(userQuery) && StrUtil.isBlank(reply)) {
            return;
        }
        try {
            log.info("FinalizeNode - persistMemory START, sessionId={}, userQuery_len={}, reply_len={}",
                    sessionId,
                    userQuery != null ? userQuery.length() : 0,
                    reply != null ? reply.length() : 0);
            if (StrUtil.isNotBlank(userQuery)) {
                chatMemory.add(sessionId, new UserMessage(userQuery));
                log.info("FinalizeNode - added UserMessage, sessionId={}, userQuery_preview={}",
                        sessionId,
                        userQuery.length() > 60 ? userQuery.substring(0, 60) + "..." : userQuery);
            }
            if (StrUtil.isNotBlank(reply)) {
                chatMemory.add(sessionId, new AssistantMessage(reply));
                log.info("FinalizeNode - added AssistantMessage, sessionId={}, reply_preview={}",
                        sessionId,
                        reply.length() > 60 ? reply.substring(0, 60) + "..." : reply);
            }
        } catch (Exception e) {
            log.warn("FinalizeNode - memory persist failed, sessionId={}, err={}",
                    sessionId, e.getMessage());
        }
    }
}
