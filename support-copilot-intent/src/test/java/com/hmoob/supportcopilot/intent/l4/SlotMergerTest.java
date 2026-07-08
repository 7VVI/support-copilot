package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.DialogActEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlotMergerTest {

    private SlotMerger merger;
    private DialogState state;

    @BeforeEach
    void setUp() {
        merger = new SlotMerger();
        state = new DialogState();
        state.setSessionId("s1");
        state.setSlotsMissing(List.of("errorCode", "productModel"));
    }

    @Test
    void merge_answerSlot_onlyFillsMissingSlots() {
        state.getSlotsFilled().put("productModel", "A100");
        state.setSlotsMissing(List.of("errorCode"));

        merger.merge(state, DialogActEnum.ANSWER_SLOT, Map.of("productModel", "X200", "errorCode", "E102"));

        assertEquals("A100", state.getSlotsFilled().get("productModel"));
        assertEquals("E102", state.getSlotsFilled().get("errorCode"));
        assertTrue(state.getSlotsMissing().isEmpty());
    }

    @Test
    void merge_refine_overwritesExistingSlots() {
        state.getSlotsFilled().put("productModel", "A100");
        state.setSlotsMissing(List.of());

        merger.merge(state, DialogActEnum.REFINE, Map.of("productModel", "X200"));

        assertEquals("X200", state.getSlotsFilled().get("productModel"));
    }

    @Test
    void merge_emptySlots_noOp() {
        state.getSlotsFilled().put("productModel", "A100");
        merger.merge(state, DialogActEnum.ANSWER_SLOT, Map.of());
        assertEquals(1, state.getSlotsFilled().size());
    }

    @Test
    void merge_answerSlot_updatesMissingList() {
        state.setSlotsMissing(List.of("errorCode", "productModel"));
        merger.merge(state, DialogActEnum.ANSWER_SLOT, Map.of("errorCode", "E102"));

        assertFalse(state.getSlotsMissing().contains("errorCode"));
        assertTrue(state.getSlotsMissing().contains("productModel"));
    }
}
