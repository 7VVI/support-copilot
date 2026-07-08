package com.hmoob.supportcopilot.common.handler;

import com.hmoob.supportcopilot.common.api.Result;
import com.hmoob.supportcopilot.common.api.ResultCode;
import com.hmoob.supportcopilot.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusiness(BusinessException e) {
        log.warn("Business exception, code={}, msg={}", e.getCode(), e.getMsg());
        Result<Void> body = new Result<>();
        body.setCode(e.getCode());
        body.setMsg(e.getMsg());
        return ResponseEntity.status(resolveHttpStatus(e.getCode())).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleUnknown(Exception e) {
        log.error("Unhandled exception", e);
        Result<Void> body = Result.error(ResultCode.INTERNAL_ERROR);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    private HttpStatus resolveHttpStatus(Integer code) {
        if (code == null) {
            return HttpStatus.OK;
        }
        if (code >= 5000) return HttpStatus.INTERNAL_SERVER_ERROR;
        if (code == 404) return HttpStatus.NOT_FOUND;
        if (code == 401) return HttpStatus.UNAUTHORIZED;
        if (code == 403) return HttpStatus.FORBIDDEN;
        if (code == 400) return HttpStatus.BAD_REQUEST;
        // 业务异常 (code >= 1000) 统一返回 HTTP 200 + body.code 字段
        return HttpStatus.OK;
    }
}
