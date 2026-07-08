package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class StubReflectionStrategyTest {

    private final StubReflectionStrategy strategy = new StubReflectionStrategy();

    @Test
    void strategyName_isStub() {
        assertEquals("stub", strategy.strategyName());
    }

    @Test
    void evaluate_returnsFixedPassingScore() {
        ReflectionInput input = new ReflectionInput();
        input.setUserQuery("test");
        input.setDraftAnswer("draft answer");

        ReflectionResult result = strategy.evaluate(input);

        assertNotNull(result);
        assertEquals(8.0, result.getTotalScore());
        assertFalse(result.getNeedsRewrite());
    }
}
