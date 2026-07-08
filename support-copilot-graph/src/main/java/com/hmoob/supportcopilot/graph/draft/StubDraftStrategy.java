package com.hmoob.supportcopilot.graph.draft;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Draft 生成 stub 策略:把 RAG chunks 字符串拼接,不调 LLM。
 * 显式 opt-in(agent.draft.strategy=stub),用于测试/省钱场景。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.draft", name = "strategy", havingValue = "stub")
public class StubDraftStrategy implements DraftStrategy {

    @Override
    public String generate(DraftInput input) {
        String query = input.getUserQuery();
        List<DocChunk> chunks = input.getRagContext() == null ? List.of() : input.getRagContext();
        String feedback = input.getReflectionFeedback();

        StringBuilder draft = new StringBuilder();
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("[根据评审反馈改进] ");
        }
        if (CollUtil.isEmpty(chunks)) {
            draft.append("关于「").append(query).append("」,我目前没有找到相关资料。");
            draft.append("(stub 回答,真实 LLM 未启用)");
        } else {
            draft.append("根据知识库,关于「").append(query).append("」:\n\n");
            String references = chunks.stream()
                    .limit(3)
                    .map(c -> {
                        String title = c.getMetadata() != null ? c.getMetadata().getTitleH1() : "";
                        return "- [" + (title == null ? "" : title) + "] " + c.getContent();
                    })
                    .collect(Collectors.joining("\n"));
            draft.append(references);
        }
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("\n\n[已根据反馈调整:").append(feedback).append("]");
        }

        log.info("StubDraftStrategy - query={}, chunks={}, feedback_present={}",
                query, chunks.size(), StrUtil.isNotBlank(feedback));
        return draft.toString();
    }

    @Override
    public String strategyName() {
        return "stub";
    }
}
