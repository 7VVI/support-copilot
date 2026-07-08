package com.hmoob.supportcopilot.domain.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class EnumContractTest {

    @Test
    void layerEnum_hasAllExpectedValues() {
        assertEquals(1, LayerEnum.L1_RULE.getCode());
        assertEquals(2, LayerEnum.L2_VECTOR.getCode());
        assertEquals(3, LayerEnum.L3_LLM.getCode());
        assertEquals(4, LayerEnum.L4_CLARIFY.getCode());
        assertEquals(5, LayerEnum.OOD.getCode());
    }

    @Test
    void businessDomainEnum_coversThreeDomains() {
        assertNotNull(BusinessDomainEnum.AFTERSALES);
        assertNotNull(BusinessDomainEnum.TECH);
        assertNotNull(BusinessDomainEnum.PRODUCT);
    }

    @Test
    void dialogStateEnum_hasStateMachineValues() {
        assertNotNull(DialogStateEnum.INIT);
        assertNotNull(DialogStateEnum.AWAITING_CLARIFY);
        assertNotNull(DialogStateEnum.CONFIRMED);
        assertNotNull(DialogStateEnum.ABANDONED);
        assertNotNull(DialogStateEnum.EXECUTED);
    }

    @Test
    void dialogActEnum_hasExpectedValues() {
        assertNotNull(DialogActEnum.ANSWER_SLOT);
        assertNotNull(DialogActEnum.REFINE);
        assertNotNull(DialogActEnum.TOPIC_SHIFT);
        assertNotNull(DialogActEnum.REJECT);
        assertNotNull(DialogActEnum.UNCLEAR);
    }

    @Test
    void topicDecisionEnum_hasThreeValues() {
        assertNotNull(TopicDecisionEnum.CONTINUATION);
        assertNotNull(TopicDecisionEnum.SHIFT);
        assertNotNull(TopicDecisionEnum.UNCLEAR);
    }
}
