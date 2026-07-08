package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FallbackExceptionTest {

    @Test
    void message_and_causes_are_preserved() {
        Throwable first = new RuntimeException("timeout");
        Throwable second = new IllegalStateException("4xx");
        FallbackException ex = new FallbackException(
                "All candidates exhausted for model=qwen-max",
                List.of(first, second));

        assertThat(ex.getMessage()).isEqualTo("All candidates exhausted for model=qwen-max");
        assertThat(ex.getCandidateCauses()).containsExactly(first, second);
        assertThat(ex.getCause()).isEqualTo(second);
    }

    @Test
    void empty_causes_does_not_throw() {
        FallbackException ex = new FallbackException("none", List.of());
        assertThat(ex.getCandidateCauses()).isEmpty();
        assertThat(ex.getCause()).isNull();
    }
}
