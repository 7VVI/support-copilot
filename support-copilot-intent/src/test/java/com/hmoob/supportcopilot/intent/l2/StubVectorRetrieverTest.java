package com.hmoob.supportcopilot.intent.l2;

import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.l2.VectorRetrievalResult.Verdict;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StubVectorRetrieverTest {

    private StubVectorRetriever retriever;

    @BeforeEach
    void setUp() {
        retriever = new StubVectorRetriever();
        retriever.simHigh = 0.85;
        retriever.simLow = 0.55;
    }

    @Test
    void retrieve_priceQuery_returnsHigh() {
        VectorRetrievalResult r = retriever.retrieve("产品A多少钱");
        assertEquals(Verdict.HIGH, r.getVerdict());
        assertEquals("intent_product_price", r.getIntentId());
        assertEquals(LayerEnum.L2_VECTOR, r.getFinalLayer());
    }

    @Test
    void retrieve_specQuery_returnsMiddle() {
        VectorRetrievalResult r = retriever.retrieve("产品规格");
        assertEquals(Verdict.MIDDLE, r.getVerdict());
        assertEquals("intent_product_spec", r.getIntentId());
    }

    @Test
    void retrieve_unknownQuery_returnsLow() {
        VectorRetrievalResult r = retriever.retrieve("asdfghjkl");
        assertEquals(Verdict.LOW, r.getVerdict());
    }
}
