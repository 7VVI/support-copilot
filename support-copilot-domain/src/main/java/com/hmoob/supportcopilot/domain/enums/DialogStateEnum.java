package com.hmoob.supportcopilot.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum DialogStateEnum {
    INIT("init", "初始状态"),
    AWAITING_CLARIFY("awaiting_clarify", "等待澄清"),
    CONFIRMED("confirmed", "意图已确认"),
    ABANDONED("abandoned", "用户放弃"),
    EXECUTED("executed", "已执行");

    private final String code;
    private final String info;
}
