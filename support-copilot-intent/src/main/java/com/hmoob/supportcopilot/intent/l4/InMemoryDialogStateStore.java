package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(prefix = "agent.dialog", name = "store", havingValue = "memory", matchIfMissing = true)
public class InMemoryDialogStateStore implements DialogStateStore {

    private final ConcurrentHashMap<String, DialogState> store = new ConcurrentHashMap<>();

    @Override
    public DialogState getOrCreate(String sessionId) {
        return store.computeIfAbsent(sessionId, id -> {
            DialogState s = new DialogState();
            s.setSessionId(id);
            return s;
        });
    }

    @Override
    public Optional<DialogState> get(String sessionId) {
        return Optional.ofNullable(store.get(sessionId));
    }

    @Override
    public void save(DialogState state) {
        store.put(state.getSessionId(), state);
    }

    @Override
    public void clear(String sessionId) {
        store.remove(sessionId);
    }
}
