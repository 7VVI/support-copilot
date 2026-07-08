package com.hmoob.supportcopilot.graph.state;

import cn.hutool.core.util.ObjectUtil;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.alibaba.cloud.ai.graph.OverAllState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ChatStateAccessor {

    private final OverAllState state;

    public ChatStateAccessor(OverAllState state) {
        this.state = state;
    }

    public String getSessionId() {
        return StateValueReader.get(state, StateKeys.SESSION_ID, "");
    }

    public String getUserQuery() {
        return StateValueReader.get(state, StateKeys.USER_QUERY, "");
    }

    public String getRewrittenQuery() {
        return StateValueReader.get(state, StateKeys.REWRITTEN_QUERY, "");
    }

    /**
     * 读 REWRITTEN_QUERIES (List<String>)。null/缺失/类型不匹配时返回空 list。
     *
     * <p>注意:经 SAA 1.1.x Jackson 序列化后,List<String> 类型保持不变,
     * 但仍然用 instanceof 防御性检查。</p>
     */
    @SuppressWarnings("unchecked")
    public List<String> getRewrittenQueries() {
        Object v = state.value(StateKeys.REWRITTEN_QUERIES).orElse(null);
        if (v instanceof List<?> list) {
            return (List<String>) list;
        }
        return Collections.emptyList();
    }

    public IntentMatchVO getIntentResult() {
        return StateValueReader.get(state, StateKeys.INTENT_RESULT);
    }

    @SuppressWarnings("unchecked")
    public List<DocChunk> getRagContext() {
        Object ctx = state.value(StateKeys.RAG_CONTEXT).orElse(null);
        if (ObjectUtil.isNull(ctx)) {
            return new ArrayList<>();
        }
        if (ctx instanceof List<?> list) {
            return (List<DocChunk>) list;
        }
        return new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    public List<WebResult> getWebContext() {
        Object ctx = state.value(StateKeys.WEB_CONTEXT).orElse(null);
        if (ObjectUtil.isNull(ctx)) {
            return new ArrayList<>();
        }
        if (ctx instanceof List<?> list) {
            return (List<WebResult>) list;
        }
        return new ArrayList<>();
    }

    public String getDraftAnswer() {
        return StateValueReader.get(state, StateKeys.DRAFT_ANSWER, "");
    }

    public String getFinalAnswer() {
        return StateValueReader.get(state, StateKeys.FINAL_ANSWER, "");
    }
}
