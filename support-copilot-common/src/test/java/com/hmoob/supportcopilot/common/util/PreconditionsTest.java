package com.hmoob.supportcopilot.common.util;

import com.hmoob.supportcopilot.common.exception.ValidationException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PreconditionsTest {

    @Test
    void checkNotBlank_throwsValidationException_whenBlank() {
        assertThrows(ValidationException.class, () -> Preconditions.checkNotBlank(null, "字段不能为空"));
        assertThrows(ValidationException.class, () -> Preconditions.checkNotBlank("", "字段不能为空"));
        assertThrows(ValidationException.class, () -> Preconditions.checkNotBlank("   ", "字段不能为空"));
    }

    @Test
    void checkNotBlank_passes_whenHasText() {
        assertDoesNotThrow(() -> Preconditions.checkNotBlank("abc", "字段不能为空"));
    }

    @Test
    void checkNotEmpty_throwsValidationException_whenEmpty() {
        assertThrows(ValidationException.class, () -> Preconditions.checkNotEmpty(null, "list 不能为空"));
        assertThrows(ValidationException.class, () -> Preconditions.checkNotEmpty(Collections.emptyList(), "list 不能为空"));
    }

    @Test
    void checkNotEmpty_passes_whenHasItems() {
        assertDoesNotThrow(() -> Preconditions.checkNotEmpty(List.of("x"), "list 不能为空"));
    }

    @Test
    void checkNotNull_throwsValidationException_whenNull() {
        assertThrows(ValidationException.class, () -> Preconditions.checkNotNull(null, "对象不能为空"));
    }
}
