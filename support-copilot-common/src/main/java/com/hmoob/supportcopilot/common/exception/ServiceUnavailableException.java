package com.hmoob.supportcopilot.common.exception;

import com.hmoob.supportcopilot.common.api.ResultCode;

public class ServiceUnavailableException extends BusinessException {
    public ServiceUnavailableException(String msg) {
        super(ResultCode.SERVICE_UNAVAILABLE, msg);
    }

    public ServiceUnavailableException(String msg, Throwable cause) {
        super(ResultCode.SERVICE_UNAVAILABLE, msg, cause);
    }
}
