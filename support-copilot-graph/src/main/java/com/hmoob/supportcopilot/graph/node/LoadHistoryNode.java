package com.hmoob.supportcopilot.graph.node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import com.hmoob.supportcopilot.graph.state.StateValueReader;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * 历史加载节点 —— 实际历史读取由下游消费者直接从 ChatMemory 拉:
 * <ul>
 *   <li>{@link com.hmoob.supportcopilot.graph.draft.LlmDraftStrategy#generate} —— 作为
 *       真正的 UserMessage/AssistantMessage 对象传入 LLM(消息边界清晰,避免文本拼装混乱)</li>
 *   <li>{@link com.hmoob.supportcopilot.graph.node.QueryRewriteNode#buildRecentContext} ——
 *       用于查询重写的指代消解</li>
 *   <li>{@link com.hmoob.supportcopilot.intent.ood.OodHandler#handle} —— OOD 路径需要看见历史
 *       才能回答"上上上个问题是什么"这类 meta 提问</li>
 * </ul>
 *
 * <p>memory 写入由 {@link FinalizeNode} 负责 —— 每轮只写 (UserMessage=原始 query, AssistantMessage=最终 reply)。</p>
 *
 * <p>节点保留在拓扑中以维持 GraphConfiguration 的边定义,本类只做 no-op。</p>
 */
@Slf4j
public class LoadHistoryNode implements NodeAction {

    @Override
    public Map<String, Object> apply(OverAllState state) {
        String sessionId = StateValueReader.get(state, StateKeys.SESSION_ID, "");
        log.debug("LoadHistoryNode no-op (history loaded lazily by consumers), sessionId={}", sessionId);
        return Map.of();
    }
}
