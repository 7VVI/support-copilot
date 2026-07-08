package com.hmoob.supportcopilot.domain.entity;

import com.hmoob.supportcopilot.domain.enums.DialogStateEnum;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
public class DialogState {
    private String sessionId;
    private DialogStateEnum currentState = DialogStateEnum.INIT;

    private String candidateIntent;
    private Double candidateConfidence;

    private Map<String, String> slotsFilled = new HashMap<>();
    private List<String> slotsMissing = new ArrayList<>();

    private Integer clarifyRound = 0;

    /** 多轮历史(精简版,只保留 user turn) */
    private List<String> recentUserTurns = new ArrayList<>();

    /** 首条 query 的 embedding,用于话题漂移检测(M3 启用) */
    private float[] topicSignature;

    /** 全局护栏:连续 UNCLEAR 次数 */
    private Integer unclearStreak = 0;

    private LocalDateTime lastActiveTime = LocalDateTime.now();

    public void incrementClarifyRound() {
        this.clarifyRound += 1;
    }

    public void incrementUnclearStreak() {
        this.unclearStreak += 1;
    }

    public void resetUnclearStreak() {
        this.unclearStreak = 0;
    }
}
