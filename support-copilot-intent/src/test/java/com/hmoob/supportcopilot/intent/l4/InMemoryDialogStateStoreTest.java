package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.DialogStateEnum;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryDialogStateStoreTest {

    @Test
    void getOrCreate_newSession_returnsNewState() {
        DialogStateStore store = new InMemoryDialogStateStore();
        DialogState s = store.getOrCreate("session-1");
        assertNotNull(s);
        assertEquals("session-1", s.getSessionId());
        assertEquals(DialogStateEnum.INIT, s.getCurrentState());
    }

    @Test
    void getOrCreate_existingSession_returnsSameInstance() {
        DialogStateStore store = new InMemoryDialogStateStore();
        DialogState s1 = store.getOrCreate("session-1");
        s1.setCandidateIntent("intent_x");
        DialogState s2 = store.getOrCreate("session-1");
        assertEquals("intent_x", s2.getCandidateIntent());
    }

    @Test
    void save_persistsState() {
        DialogStateStore store = new InMemoryDialogStateStore();
        DialogState s = store.getOrCreate("session-1");
        s.setCandidateIntent("intent_y");
        store.save(s);

        Optional<DialogState> loaded = store.get("session-1");
        assertTrue(loaded.isPresent());
        assertEquals("intent_y", loaded.get().getCandidateIntent());
    }

    @Test
    void clear_removesState() {
        DialogStateStore store = new InMemoryDialogStateStore();
        store.getOrCreate("session-1");
        store.clear("session-1");
        assertTrue(store.get("session-1").isEmpty());
    }
}
