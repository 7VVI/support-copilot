package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.dto.ReflectionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy", havingValue = "stub")
public class StubReflectionStrategy implements ReflectionStrategy {

    private static final double STUB_SCORE = 8.0;

    @Override
    public ReflectionResult evaluate(ReflectionInput input) {
        log.info("StubReflectionStrategy evaluated (passthrough), query={}, score={}",
                input.getUserQuery(), STUB_SCORE);

        ReflectionResult result = new ReflectionResult();
        result.setTotalScore(STUB_SCORE);
        result.setNeedsRewrite(false);
        result.setFeedback("Stub 评审:固定通过");
        return result;
    }

    @Override
    public String strategyName() {
        return "stub";
    }
}
