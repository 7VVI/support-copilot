package com.hmoob.supportcopilot.graph.draft;

public interface DraftStrategy {

    String generate(DraftInput input);

    String strategyName();
}
