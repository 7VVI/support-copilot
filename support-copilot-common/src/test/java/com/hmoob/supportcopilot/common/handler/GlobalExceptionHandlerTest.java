package com.hmoob.supportcopilot.common.handler;

import com.hmoob.supportcopilot.common.api.Result;
import com.hmoob.supportcopilot.common.api.ResultCode;
import com.hmoob.supportcopilot.common.exception.BusinessException;
import com.hmoob.supportcopilot.common.exception.NotFoundException;
import com.hmoob.supportcopilot.common.exception.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handleBusinessException_returnsBusinessErrorCode() {
        BusinessException e = new BusinessException(ResultCode.BUSINESS_ERROR, "订单不存在");
        ResponseEntity<Result<Void>> resp = handler.handleBusiness(e);
        assertEquals(ResultCode.BUSINESS_ERROR.getCode(), resp.getBody().getCode());
        assertEquals("订单不存在", resp.getBody().getMsg());
    }

    @Test
    void handleNotFound_returns404Code() {
        NotFoundException e = new NotFoundException("doc-123");
        ResponseEntity<Result<Void>> resp = handler.handleBusiness(e);
        assertEquals(ResultCode.NOT_FOUND.getCode(), resp.getBody().getCode());
    }

    @Test
    void handleGenericException_returnsInternalErrorCode() {
        Exception e = new RuntimeException("NPE");
        ResponseEntity<Result<Void>> resp = handler.handleUnknown(e);
        assertEquals(ResultCode.INTERNAL_ERROR.getCode(), resp.getBody().getCode());
        // 出于安全考虑,msg 不暴露原始异常
        assertEquals(ResultCode.INTERNAL_ERROR.getInfo(), resp.getBody().getMsg());
    }
}
