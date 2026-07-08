package com.hmoob.supportcopilot.common.exception;

import com.hmoob.supportcopilot.common.api.ResultCode;

public class NotFoundException extends BusinessException {
    public NotFoundException(String msg) {
        super(ResultCode.NOT_FOUND, msg);
    }
}
