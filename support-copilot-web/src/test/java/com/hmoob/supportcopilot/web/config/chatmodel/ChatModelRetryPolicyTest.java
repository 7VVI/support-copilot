package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.util.List;

import org.springframework.http.HttpStatusCode;

import static org.assertj.core.api.Assertions.assertThat;

class ChatModelRetryPolicyTest {

    private final ChatModelRetryPolicy policy = new ChatModelRetryPolicy(List.of(
            "java.net.SocketTimeoutException",
            "org.springframework.web.client.HttpServerErrorException",
            "org.springframework.web.client.ResourceAccessException"
    ));

    @Test
    void socket_timeout_is_retryable() {
        assertThat(policy.isRetryable(new ResourceAccessException("timeout", new SocketTimeoutException()))).isTrue();
    }

    @Test
    void http_5xx_is_retryable() {
        assertThat(policy.isRetryable(HttpServerErrorException.create(HttpStatusCode.valueOf(500), "server err", null, new byte[0], null))).isTrue();
    }

    @Test
    void http_429_is_not_in_default_list() {
        // 默认 retryableExceptions 不含 HttpClientErrorException,429 走"不重试,切档"
        assertThat(policy.isRetryable(HttpClientErrorException.create(HttpStatusCode.valueOf(429), "too many", null, new byte[0], null))).isFalse();
    }

    @Test
    void http_400_is_not_retryable() {
        assertThat(policy.isRetryable(HttpClientErrorException.create(HttpStatusCode.valueOf(400), "bad req", null, new byte[0], null))).isFalse();
    }

    @Test
    void wrapped_retryable_is_detected_5_levels_deep() {
        Throwable root = new ResourceAccessException("timeout", new SocketTimeoutException());
        Throwable l1 = new IllegalStateException("wrap1", root);
        Throwable l2 = new RuntimeException("wrap2", l1);
        Throwable l3 = new RuntimeException("wrap3", l2);
        Throwable l4 = new RuntimeException("wrap4", l3);

        assertThat(policy.isRetryable(l4)).isTrue();
    }

    @Test
    void null_is_not_retryable() {
        assertThat(policy.isRetryable(null)).isFalse();
    }

    @Test
    void plain_runtime_exception_is_not_retryable() {
        assertThat(policy.isRetryable(new RuntimeException("NPE"))).isFalse();
    }
}
