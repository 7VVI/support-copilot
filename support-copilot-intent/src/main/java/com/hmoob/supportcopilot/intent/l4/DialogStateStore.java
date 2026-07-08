package com.hmoob.supportcopilot.intent.l4;

import com.hmoob.supportcopilot.domain.entity.DialogState;

import java.util.Optional;

public interface DialogStateStore {

    DialogState getOrCreate(String sessionId);

    Optional<DialogState> get(String sessionId);

    void save(DialogState state);

    void clear(String sessionId);
}
