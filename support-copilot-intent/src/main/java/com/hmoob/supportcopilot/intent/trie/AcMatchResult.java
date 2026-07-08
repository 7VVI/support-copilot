package com.hmoob.supportcopilot.intent.trie;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.Set;

@Data
@AllArgsConstructor
public class AcMatchResult {
    private Set<String> matchedKeywords;
    private int hitCount;
}
