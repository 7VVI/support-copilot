package com.hmoob.supportcopilot.intent.l1;

import cn.hutool.core.collection.CollUtil;
import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import com.hmoob.supportcopilot.intent.trie.AcMatchResult;
import com.hmoob.supportcopilot.intent.trie.AhoCorasickTrie;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class L1RuleMatcher {

    private final AhoCorasickTrie trie;
    private final IntentCatalogLoader catalogLoader;

    public MatchResult match(String query) {
        long start = System.currentTimeMillis();
        AcMatchResult ac = trie.scan(query);
        if (CollUtil.isEmpty(ac.getMatchedKeywords())) {
            return MatchResult.miss();
        }

        Map<String, Integer> intentScore = new HashMap<>();
        for (Intent intent : catalogLoader.getIntentList()) {
            if (CollUtil.isEmpty(intent.getKeywords())) {
                continue;
            }
            for (String kw : intent.getKeywords()) {
                if (ac.getMatchedKeywords().contains(kw)) {
                    intentScore.merge(intent.getId(), 1, Integer::sum);
                }
            }
        }

        if (intentScore.isEmpty()) {
            return MatchResult.miss();
        }

        String bestIntent = intentScore.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);

        long cost = System.currentTimeMillis() - start;
        log.info("L1 matched, query={}, intent={}, latencyMs={}", query, bestIntent, cost);

        return MatchResult.builder()
                .finalLayer(LayerEnum.L1_RULE)
                .intentId(bestIntent)
                .confidence(1.0)
                .latencyMs(cost)
                .build();
    }

    @lombok.Builder
    @lombok.Data
    public static class MatchResult {
        private LayerEnum finalLayer;
        private String intentId;
        private Double confidence;
        private long latencyMs;

        public static MatchResult miss() {
            return MatchResult.builder()
                    .finalLayer(null)
                    .build();
        }

        public boolean hit() {
            return this.intentId != null;
        }
    }
}
