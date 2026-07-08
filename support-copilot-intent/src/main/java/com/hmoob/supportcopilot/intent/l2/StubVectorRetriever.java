package com.hmoob.supportcopilot.intent.l2;

import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.intent.l2", name = "impl", havingValue = "stub", matchIfMissing = true)
public class StubVectorRetriever implements L2VectorRetriever {

    @Value("${agent.intent.l2.sim-high:0.85}")
    public double simHigh;

    @Value("${agent.intent.l2.sim-low:0.55}")
    public double simLow;

    @Override
    public VectorRetrievalResult retrieve(String query) {
        long start = System.currentTimeMillis();

        String intentId = null;
        double similarity = 0.0;

        if (query.contains("价格") || query.contains("多少钱") || query.contains("优惠")) {
            intentId = "intent_product_price";
            similarity = 0.92;
        } else if (query.contains("规格") || query.contains("参数") || query.contains("配置")) {
            intentId = "intent_product_spec";
            similarity = 0.70;
        } else if (query.contains("API") || query.contains("SDK") || query.contains("接口")) {
            intentId = "intent_tech_doc";
            similarity = 0.78;
        } else {
            similarity = 0.30;
        }

        VectorRetrievalResult.Verdict verdict;
        if (similarity >= simHigh) {
            verdict = VectorRetrievalResult.Verdict.HIGH;
        } else if (similarity >= simLow) {
            verdict = VectorRetrievalResult.Verdict.MIDDLE;
        } else {
            verdict = VectorRetrievalResult.Verdict.LOW;
        }

        long cost = System.currentTimeMillis() - start;
        log.info("L2(stub) retrieved, query={}, intent={}, sim={}, verdict={}, latencyMs={}",
                query, intentId, similarity, verdict, cost);

        return VectorRetrievalResult.builder()
                .finalLayer(LayerEnum.L2_VECTOR)
                .intentId(intentId)
                .similarity(similarity)
                .verdict(verdict)
                .build();
    }
}
