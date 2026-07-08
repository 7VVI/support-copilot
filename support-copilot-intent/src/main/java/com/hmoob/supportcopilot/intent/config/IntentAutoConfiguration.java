package com.hmoob.supportcopilot.intent.config;

import com.hmoob.supportcopilot.intent.trie.AhoCorasickTrie;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@AutoConfiguration
@ComponentScan(basePackages = "com.hmoob.supportcopilot.intent")
@EnableConfigurationProperties(IntentLayerProperties.class)
@RequiredArgsConstructor
public class IntentAutoConfiguration {

    private final IntentCatalogLoader catalogLoader;
    private final AhoCorasickTrie ahoCorasickTrie;

    @PostConstruct
    public void initCatalog() {
        catalogLoader.load();
        Set<String> keywords = catalogLoader.getIntentList().stream()
                .flatMap(i -> i.getKeywords().stream())
                .collect(Collectors.toSet());
        ahoCorasickTrie.rebuild(keywords);
        log.info("AhoCorasickTrie rebuilt with {} keywords", keywords.size());
    }
}

