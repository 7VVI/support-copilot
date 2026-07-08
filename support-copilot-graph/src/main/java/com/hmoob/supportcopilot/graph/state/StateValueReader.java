package com.hmoob.supportcopilot.graph.state;

import com.alibaba.cloud.ai.graph.OverAllState;

import java.util.List;
import java.util.Optional;

/**
 * SAA 1.1.x 状态读取辅助。
 *
 * <p>SAA 1.1.x 的 OverAllState 在节点间流转时会经过 Jackson 序列化,
 * 两个副作用需要兜底:
 * <ul>
 *   <li>枚举会被转成 {@code name()} 字符串</li>
 *   <li>单值会被包进 List</li>
 * </ul>
 * 本类统一处理:List 取末尾元素,字符串按目标类型还原(枚举/数值/布尔)。</p>
 */
public final class StateValueReader {

    private StateValueReader() {}

    @SuppressWarnings("unchecked")
    public static <T> T get(OverAllState state, String key, T defaultValue) {
        Object v = unwrap(state.value(key));
        if (v == null) {
            return defaultValue;
        }
        if (v == defaultValue) {
            return defaultValue;
        }
        if (v.getClass().isInstance(defaultValue)) {
            return (T) v;
        }
        if (v instanceof String s && defaultValue instanceof Enum<?>) {
            try {
                @SuppressWarnings("rawtypes")
                Class<? extends Enum> enumType = ((Enum<?>) defaultValue).getDeclaringClass();
                return (T) Enum.valueOf(enumType, s);
            } catch (IllegalArgumentException ignored) {
                return defaultValue;
            }
        }
        try {
            return (T) v;
        } catch (ClassCastException e) {
            return defaultValue;
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T get(OverAllState state, String key) {
        Object v = unwrap(state.value(key));
        return (T) v;
    }

    private static Object unwrap(Optional<Object> opt) {
        if (opt.isEmpty()) {
            return null;
        }
        Object v = opt.get();
        if (v instanceof List<?> list) {
            return list.isEmpty() ? null : list.get(list.size() - 1);
        }
        return v;
    }
}
