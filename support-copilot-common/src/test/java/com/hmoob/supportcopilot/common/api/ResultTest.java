package com.hmoob.supportcopilot.common.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ResultTest {

    @Test
    void success_withData_returnsOkCode() {
        Result<String> r = Result.success("hello");
        assertEquals(ResultCode.OK.getCode(), r.getCode());
        assertEquals("hello", r.getData());
        assertNull(r.getMsg());
    }

    @Test
    void success_noData_returnsOkCodeAndNullData() {
        Result<Void> r = Result.success();
        assertEquals(ResultCode.OK.getCode(), r.getCode());
        assertNull(r.getData());
    }

    @Test
    void error_withCodeAndMsg_returnsGivenValues() {
        Result<Void> r = Result.error(ResultCode.BUSINESS_ERROR, "boom");
        assertEquals(ResultCode.BUSINESS_ERROR.getCode(), r.getCode());
        assertEquals("boom", r.getMsg());
        assertNull(r.getData());
    }

    @Test
    void error_withOnlyResultCode_usesDefaultMsg() {
        Result<Void> r = Result.error(ResultCode.NOT_FOUND);
        assertEquals(ResultCode.NOT_FOUND.getCode(), r.getCode());
        assertEquals(ResultCode.NOT_FOUND.getInfo(), r.getMsg());
    }
}
