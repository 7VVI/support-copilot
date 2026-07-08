package com.hmoob.supportcopilot.common.exception;

import com.hmoob.supportcopilot.common.api.ResultCode;

public class ValidationException extends BusinessException {
    public ValidationException(String msg) {
        super(ResultCode.BAD_REQUEST, msg);
    }
}
