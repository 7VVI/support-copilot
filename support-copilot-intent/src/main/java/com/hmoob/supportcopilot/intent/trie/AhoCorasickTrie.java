package com.hmoob.supportcopilot.intent.trie;

import org.ahocorasick.trie.Emit;
import org.ahocorasick.trie.Trie;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class AhoCorasickTrie {

    private volatile Trie trie;

    public synchronized void rebuild(Set<String> keywords) {
        this.trie = Trie.builder()
                .ignoreCase()
                .addKeywords(keywords)
                .build();
    }

    public AcMatchResult scan(String text) {
        if (trie == null) {
            return new AcMatchResult(Set.of(), 0);
        }
        Collection<Emit> emits = trie.parseText(text);
        Set<String> hits = emits.stream()
                .map(Emit::getKeyword)
                .collect(Collectors.toSet());
        return new AcMatchResult(hits, hits.size());
    }

    public boolean containsAny(String text) {
        return scan(text).getHitCount() > 0;
    }
}
