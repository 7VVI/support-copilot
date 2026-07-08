package com.hmoob.supportcopilot.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum TopicDecisionEnum {
    CONTINUATION("continuation", "话题延续,继续填槽"),
    SHIFT("shift", "话题转移,重置流程"),
    UNCLEAR("unclear", "无法判断,需再次澄清");

    private final String code;
    private final String info;
}
