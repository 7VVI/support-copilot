package com.hmoob.supportcopilot.common.exception;

import com.hmoob.supportcopilot.common.api.ResultCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BusinessExceptionTest {

    @Test
    void businessException_carriesCodeAndMsg() {
        BusinessException e = new BusinessException(ResultCode.BUSINESS_ERROR, "订单不存在");
        assertEquals(ResultCode.BUSINESS_ERROR.getCode(), e.getCode());
        assertEquals("订单不存在", e.getMsg());
    }

    @Test
    void notFoundException_defaultsToNotFoundCode() {
        NotFoundException e = new NotFoundException("doc-123");
        assertEquals(ResultCode.NOT_FOUND.getCode(), e.getCode());
    }

    @Test
    void serviceUnavailableException_defaultsToServiceUnavailable() {
        ServiceUnavailableException e = new ServiceUnavailableException("LLM timeout");
        assertEquals(ResultCode.SERVICE_UNAVAILABLE.getCode(), e.getCode());
    }

    @Test
    void validationException_defaultsToBadRequest() {
        ValidationException e = new ValidationException("sessionId 不能为空");
        assertEquals(ResultCode.BAD_REQUEST.getCode(), e.getCode());
    }
}
