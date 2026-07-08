package com.hmoob.supportcopilot.graph;

import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.graph.config.ChatRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class ChatRunnerIntegrationTest {

    @Autowired
    private ChatRunner chatRunner;

    @Test
    void t01_l1RuleHit_returnsAftersales() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s1");
        bo.setQuery("产品A错误码 E102 是什么意思");
        IntentMatchVO vo = chatRunner.run(bo);
        assertNotNull(vo);
        assertEquals(LayerEnum.L1_RULE, vo.getFinalLayer());
        assertEquals("intent_aftersales_troubleshoot", vo.getIntentId());
    }

    @Test
    void t07_oodReject_returnsOodLayer() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s2");
        bo.setQuery("asdfghjkl");
        IntentMatchVO vo = chatRunner.run(bo);
        assertNotNull(vo);
        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
        assertTrue(vo.getReply() != null && !vo.getReply().isEmpty());
    }
}
