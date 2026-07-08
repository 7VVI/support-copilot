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

@SpringBootTest
class ReflectionFlowTest {

    @Autowired
    private ChatRunner chatRunner;

    @Test
    void reflect_stubStrategy_passesThrough() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("rs1");
        bo.setQuery("API SDK");
        IntentMatchVO vo = chatRunner.run(bo);

        assertNotNull(vo);
        assertEquals(LayerEnum.L1_RULE, vo.getFinalLayer());
        assertEquals("intent_tech_doc", vo.getIntentId());
    }

    @Test
    void reflect_oodPath_doesNotInvoke() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("rs2");
        bo.setQuery("asdfghjkl");
        IntentMatchVO vo = chatRunner.run(bo);

        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
    }
}
