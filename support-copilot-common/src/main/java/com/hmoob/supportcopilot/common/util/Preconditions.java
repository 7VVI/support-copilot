package com.hmoob.supportcopilot.common.util;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.common.exception.ValidationException;

import java.util.Collection;

public final class Preconditions {

    private Preconditions() {}

    public static void checkNotBlank(String s, String errMsg) {
        if (StrUtil.isBlank(s)) {
            throw new ValidationException(errMsg);
        }
    }

    public static void checkNotNull(Object o, String errMsg) {
        if (ObjectUtil.isNull(o)) {
            throw new ValidationException(errMsg);
        }
    }

    public static void checkNotEmpty(Collection<?> c, String errMsg) {
        if (CollUtil.isEmpty(c)) {
            throw new ValidationException(errMsg);
        }
    }
}
