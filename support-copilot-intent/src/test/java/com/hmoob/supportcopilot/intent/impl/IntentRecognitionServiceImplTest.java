package com.hmoob.supportcopilot.intent.impl;

import com.hmoob.supportcopilot.common.config.BrandProperties;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.IntentRecognitionService;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import com.hmoob.supportcopilot.intent.config.IntentLayerProperties;
import com.hmoob.supportcopilot.intent.l1.L1RuleMatcher;
import com.hmoob.supportcopilot.intent.l2.StubVectorRetriever;
import com.hmoob.supportcopilot.intent.l3.L3LlmClassifier;
import com.hmoob.supportcopilot.intent.l4.DialogActClassifier;
import com.hmoob.supportcopilot.intent.l4.DialogStateStore;
import com.hmoob.supportcopilot.intent.l4.InMemoryDialogStateStore;
import com.hmoob.supportcopilot.intent.l4.L4ClarificationHandler;
import com.hmoob.supportcopilot.intent.l4.SlotMerger;
import com.hmoob.supportcopilot.intent.ood.OodHandler;
import com.hmoob.supportcopilot.intent.trie.AhoCorasickTrie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentRecognitionServiceImplTest {

    private IntentRecognitionService service;

    @BeforeEach
    void setUp() {
        IntentCatalogLoader catalogLoader = new IntentCatalogLoader();
        catalogLoader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        catalogLoader.load();

        AhoCorasickTrie trie = new AhoCorasickTrie();
        trie.rebuild(catalogLoader.getIntentList().stream()
                .flatMap(i -> i.getKeywords().stream())
                .collect(Collectors.toSet()));

        L1RuleMatcher l1 = new L1RuleMatcher(trie, catalogLoader);
        StubVectorRetriever l2 = new StubVectorRetriever();
        l2.simHigh = 0.85;
        l2.simLow = 0.55;
        L3LlmClassifier l3 = new L3LlmClassifier(null, catalogLoader);
        DialogStateStore stateStore = new InMemoryDialogStateStore();
        SlotMerger slotMerger = new SlotMerger();
        DialogActClassifier classifier = new DialogActClassifier();
        L4ClarificationHandler l4 = new L4ClarificationHandler(stateStore, classifier, slotMerger, catalogLoader);
        l4.maxRounds = 2;
        OodHandler ood = new OodHandler(catalogLoader, null, null, new BrandProperties());

        service = new IntentRecognitionServiceImpl(l1, l2, l3, l4, ood, stateStore, new IntentLayerProperties());
    }

    @Test
    void t01_l1RuleHit() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s1");
        bo.setQuery("产品A错误码 E102 是什么意思");
        IntentMatchVO vo = service.recognize(bo);
        assertEquals(LayerEnum.L1_RULE, vo.getFinalLayer());
        assertEquals("intent_aftersales_troubleshoot", vo.getIntentId());
        assertEquals(1.0, vo.getConfidence());
    }

    @Test
    void t02_l2LowPath_oodReject() {
        // Query bypasses L1 (no keyword match), L2 Stub returns LOW (0.30) -> OOD
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s2");
        bo.setQuery("X100");
        IntentMatchVO vo = service.recognize(bo);
        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
        assertNull(vo.getIntentId());
    }

    @Test
    void t07_oodReject() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s3");
        bo.setQuery("asdfghjkl");
        IntentMatchVO vo = service.recognize(bo);
        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
        assertNull(vo.getIntentId());
        assertTrue(vo.getReply().contains("超出") || vo.getReply().contains("支持范围"));
    }

    @Test
    void t08_l2Disabled_doesNotInvokeVectorRetrieval() {
        // 用一个"毒 L2"——若 retrieve() 被调用就抛 AssertionError。
        // L2 正确关闭时 retrieve() 永不调用,测试通过;关闭逻辑失效则会抛。
        IntentLayerProperties layerProps = new IntentLayerProperties();
        layerProps.getL2().setEnabled(false);

        StubVectorRetriever poisonL2 = new StubVectorRetriever() {
            @Override
            public com.hmoob.supportcopilot.intent.l2.VectorRetrievalResult retrieve(String query) {
                throw new AssertionError("L2.retrieve must not be called when l2.enabled=false");
            }
        };

        IntentRecognitionServiceImpl l2DisabledService = rebuildService(poisonL2, layerProps);

        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("s_l2off");
        bo.setQuery("X100");
        // 不抛异常即代表 L2 被成功跳过
        l2DisabledService.recognize(bo);
    }

    private IntentRecognitionServiceImpl rebuildService(StubVectorRetriever l2, IntentLayerProperties layerProps) {
        IntentCatalogLoader catalogLoader = new IntentCatalogLoader();
        catalogLoader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        catalogLoader.load();

        AhoCorasickTrie trie = new AhoCorasickTrie();
        trie.rebuild(catalogLoader.getIntentList().stream()
                .flatMap(i -> i.getKeywords().stream())
                .collect(Collectors.toSet()));

        L1RuleMatcher l1 = new L1RuleMatcher(trie, catalogLoader);
        L3LlmClassifier l3 = new L3LlmClassifier(null, catalogLoader);
        DialogStateStore stateStore = new InMemoryDialogStateStore();
        SlotMerger slotMerger = new SlotMerger();
        DialogActClassifier classifier = new DialogActClassifier();
        L4ClarificationHandler l4 = new L4ClarificationHandler(stateStore, classifier, slotMerger, catalogLoader);
        l4.maxRounds = 2;
        OodHandler ood = new OodHandler(catalogLoader, null, null, new BrandProperties());

        return new IntentRecognitionServiceImpl(l1, l2, l3, l4, ood, stateStore, layerProps);
    }
}
