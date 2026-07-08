package com.hmoob.supportcopilot.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum BusinessDomainEnum {
    AFTERSALES("aftersales", "售后服务"),
    TECH("tech", "技术服务"),
    PRODUCT("product", "产品咨询"),
    UNKNOWN("unknown", "未识别");

    private final String code;
    private final String info;
}
