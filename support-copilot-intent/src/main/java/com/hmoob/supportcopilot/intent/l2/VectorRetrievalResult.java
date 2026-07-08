package com.hmoob.supportcopilot.intent.l2;

import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class VectorRetrievalResult {
    private LayerEnum finalLayer;
    private String intentId;
    private Double similarity;
    private Verdict verdict;

    public enum Verdict {
        HIGH,
        MIDDLE,
        LOW
    }
}
