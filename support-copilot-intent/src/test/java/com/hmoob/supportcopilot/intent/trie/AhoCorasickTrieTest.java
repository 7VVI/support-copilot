package com.hmoob.supportcopilot.intent.trie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AhoCorasickTrieTest {

    private AhoCorasickTrie trie;

    @BeforeEach
    void setUp() {
        trie = new AhoCorasickTrie();
        trie.rebuild(Set.of("错误码", "故障", "API", "价格"));
    }

    @Test
    void scan_findsAllKeywords() {
        AcMatchResult result = trie.scan("产品A错误码 E102，是不是故障？");
        assertEquals(2, result.getHitCount());
        assertTrue(result.getMatchedKeywords().contains("错误码"));
        assertTrue(result.getMatchedKeywords().contains("故障"));
    }

    @Test
    void scan_caseInsensitive() {
        AcMatchResult result = trie.scan("你们 api 文档在哪");
        assertEquals(1, result.getHitCount());
        assertTrue(result.getMatchedKeywords().contains("API"));
    }

    @Test
    void scan_noMatch_returnsEmpty() {
        AcMatchResult result = trie.scan("今天天气不错");
        assertEquals(0, result.getHitCount());
        assertTrue(result.getMatchedKeywords().isEmpty());
    }

    @Test
    void containsAny_trueWhenHit() {
        assertTrue(trie.containsAny("价格多少"));
    }

    @Test
    void containsAny_falseWhenNoHit() {
        assertFalse(trie.containsAny("完全无关的文本"));
    }

    @Test
    void scan_beforeRebuild_returnsEmpty() {
        AhoCorasickTrie fresh = new AhoCorasickTrie();
        AcMatchResult result = fresh.scan("anything");
        assertEquals(0, result.getHitCount());
    }
}
