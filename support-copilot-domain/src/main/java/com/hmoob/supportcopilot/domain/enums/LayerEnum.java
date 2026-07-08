package com.hmoob.supportcopilot.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum LayerEnum {
    L1_RULE(1, "规则匹配"),
    L2_VECTOR(2, "向量检索"),
    L3_LLM(3, "LLM 分类"),
    L4_CLARIFY(4, "Few-Slot 澄清"),
    OOD(5, "Out-of-Domain 拒答");

    private final int code;
    private final String info;
}
