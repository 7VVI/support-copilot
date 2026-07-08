package com.hmoob.supportcopilot.common.api;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum ResultCode {
    OK(0, "OK"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未认证"),
    FORBIDDEN(403, "无权限"),
    NOT_FOUND(404, "资源不存在"),
    BUSINESS_ERROR(1000, "业务异常"),
    SERVICE_UNAVAILABLE(1001, "服务暂不可用"),
    INTERNAL_ERROR(5000, "系统内部错误");

    private final int code;
    private final String info;
}
