package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class L4ClarificationHandlerTest {

    private L4ClarificationHandler handler;
    private DialogStateStore stateStore;
    private IntentCatalogLoader catalogLoader;

    @BeforeEach
    void setUp() {
        catalogLoader = new IntentCatalogLoader();
        catalogLoader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        catalogLoader.load();
        stateStore = new InMemoryDialogStateStore();
        SlotMerger slotMerger = new SlotMerger();
        DialogActClassifier classifier = new DialogActClassifier();
        // Use defaults from T13 implementer's asymmetric scoring (already in class)
        handler = new L4ClarificationHandler(stateStore, classifier, slotMerger, catalogLoader);
        handler.maxRounds = 2;
    }

    @Test
    void enterClarify_asksFirstMissingSlot() {
        IntentMatchVO vo = handler.enterClarify("s1", "intent_aftersales_troubleshoot", 0.6, new HashMap<>());
        assertEquals(LayerEnum.L4_CLARIFY, vo.getFinalLayer());
        assertTrue(vo.getNeedUserResponse());
        assertTrue(vo.getReply().contains("错误码"));
    }

    @Test
    void handleUserResponse_topicShift_returnsShiftFlag() {
        handler.enterClarify("s1", "intent_aftersales_troubleshoot", 0.6, new HashMap<>());
        IntentMatchVO vo = handler.handleUserResponse("s1", "算了帮我订机票");
        assertTrue(vo.getTopicShift());
    }

    @Test
    void handleUserResponse_continuation_missingSlot_asksAgain() {
        handler.enterClarify("s1", "intent_aftersales_troubleshoot", 0.6, new HashMap<>());
        IntentMatchVO vo = handler.handleUserResponse("s1", "那 E102 呢");
        assertEquals(LayerEnum.L4_CLARIFY, vo.getFinalLayer());
        assertTrue(vo.getNeedUserResponse());
    }

    @Test
    void handleUserResponse_maxRoundsExceeded_forcesOod() {
        handler.enterClarify("s1", "intent_aftersales_troubleshoot", 0.6, new HashMap<>());
        stateStore.getOrCreate("s1").setClarifyRound(2);
        IntentMatchVO vo = handler.handleUserResponse("s1", "嗯");
        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
    }
}
