package com.hmoob.supportcopilot.domain.dto;

import lombok.Data;

@Data
public class IntentRecognizeBO {
    private String sessionId;
    private String query;
}
