package com.hmoob.supportcopilot.domain.dto;

import lombok.Data;

@Data
public class ReflectionResult {
    /** 0-10 总分 */
    private Double totalScore;
    /** 是否需要重写 */
    private Boolean needsRewrite;
    /** 评审反馈(给重写 prompt 用) */
    private String feedback;
}
