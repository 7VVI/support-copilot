package com.hmoob.supportcopilot.graph.draft;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.DocMetadata;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubDraftStrategyTest {

    private final StubDraftStrategy strategy = new StubDraftStrategy();

    @Test
    void generate_emptyRagContext_returnsNotFoundMessage() {
        DraftInput input = new DraftInput();
        input.setUserQuery("E102 错误");
        input.setRagContext(List.of());
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = strategy.generate(input);

        assertTrue(draft.contains("关于「E102 错误」"));
        assertTrue(draft.contains("没有找到相关资料"));
    }

    @Test
    void generate_withChunks_concatenatesFirstThree() {
        DocChunk c1 = newChunk("文档A", "内容A");
        DocChunk c2 = newChunk("文档B", "内容B");
        DraftInput input = new DraftInput();
        input.setUserQuery("怎么退货");
        input.setRagContext(List.of(c1, c2));
        input.setDomain(BusinessDomainEnum.AFTERSALES);

        String draft = strategy.generate(input);

        assertTrue(draft.contains("根据知识库,关于「怎么退货」"));
        assertTrue(draft.contains("[文档A] 内容A"));
        assertTrue(draft.contains("[文档B] 内容B"));
    }

    @Test
    void generate_withFeedback_prependsRetryMarker() {
        DraftInput input = new DraftInput();
        input.setUserQuery("q");
        input.setRagContext(List.of());
        input.setReflectionFeedback("补充步骤");

        String draft = strategy.generate(input);

        assertTrue(draft.startsWith("[根据评审反馈改进]"));
        assertTrue(draft.contains("[已根据反馈调整:补充步骤]"));
    }

    @Test
    void strategyName_isStub() {
        assertEquals("stub", strategy.strategyName());
    }

    private DocChunk newChunk(String title, String content) {
        DocChunk c = new DocChunk();
        DocMetadata m = new DocMetadata();
        m.setTitleH1(title);
        c.setMetadata(m);
        c.setContent(content);
        return c;
    }
}
