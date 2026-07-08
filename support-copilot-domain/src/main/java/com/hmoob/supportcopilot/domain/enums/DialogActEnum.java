package com.hmoob.supportcopilot.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum DialogActEnum {
    ANSWER_SLOT("answer_slot", "补全槽位"),
    REFINE("refine", "修正槽位"),
    TOPIC_SHIFT("topic_shift", "话题转移"),
    REJECT("reject", "用户拒绝/放弃"),
    UNCLEAR("unclear", "无法判断");

    private final String code;
    private final String info;
}
