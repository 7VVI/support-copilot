package com.hmoob.supportcopilot.intent.l1;

import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import com.hmoob.supportcopilot.intent.trie.AhoCorasickTrie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class L1RuleMatcherTest {

    private L1RuleMatcher matcher;
    private IntentCatalogLoader catalogLoader;

    @BeforeEach
    void setUp() {
        catalogLoader = new IntentCatalogLoader();
        catalogLoader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        catalogLoader.load();

        AhoCorasickTrie trie = new AhoCorasickTrie();
        Set<String> keywords = catalogLoader.getIntentList().stream()
                .flatMap(i -> i.getKeywords().stream())
                .collect(Collectors.toSet());
        trie.rebuild(keywords);

        matcher = new L1RuleMatcher(trie, catalogLoader);
    }

    @Test
    void match_keywordHit_returnsL1Rule() {
        L1RuleMatcher.MatchResult r = matcher.match("产品A错误码 E102 是什么意思");
        assertTrue(r.hit());
        assertEquals(LayerEnum.L1_RULE, r.getFinalLayer());
        assertEquals("intent_aftersales_troubleshoot", r.getIntentId());
        assertEquals(1.0, r.getConfidence());
    }

    @Test
    void match_noKeywordHit_returnsMiss() {
        L1RuleMatcher.MatchResult r = matcher.match("今天天气真好");
        assertFalse(r.hit());
        assertNull(r.getIntentId());
    }

    @Test
    void match_multipleKeywordHits_picksHighestScoringIntent() {
        L1RuleMatcher.MatchResult r = matcher.match("退货价格怎么算");
        assertTrue(r.hit());
        assertTrue(r.getIntentId().equals("intent_aftersales_return")
                || r.getIntentId().equals("intent_product_price"));
    }
}
