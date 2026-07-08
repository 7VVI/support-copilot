package com.hmoob.supportcopilot.common.exception;

import com.hmoob.supportcopilot.common.api.ResultCode;
import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException {

    private final Integer code;
    private final String msg;

    public BusinessException(ResultCode rc) {
        this(rc, rc.getInfo());
    }

    public BusinessException(ResultCode rc, String msg) {
        super(msg);
        this.code = rc.getCode();
        this.msg = msg;
    }

    public BusinessException(ResultCode rc, String msg, Throwable cause) {
        super(msg, cause);
        this.code = rc.getCode();
        this.msg = msg;
    }
}
