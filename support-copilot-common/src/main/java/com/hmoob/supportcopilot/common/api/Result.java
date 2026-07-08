package com.hmoob.supportcopilot.common.api;

import lombok.Data;

@Data
public class Result<T> {
    private Integer code;
    private String msg;
    private T data;

    public static <T> Result<T> success() {
        return success(null);
    }

    public static <T> Result<T> success(T data) {
        Result<T> r = new Result<>();
        r.code = ResultCode.OK.getCode();
        r.data = data;
        return r;
    }

    public static <T> Result<T> error(ResultCode rc) {
        return error(rc, rc.getInfo());
    }

    public static <T> Result<T> error(ResultCode rc, String msg) {
        Result<T> r = new Result<>();
        r.code = rc.getCode();
        r.msg = msg;
        return r;
    }
}
