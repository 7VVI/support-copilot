package com.hmoob.supportcopilot.web.config.chatmodel;

import java.util.List;

/**
 * 主降级链所有候选都失败时抛出。
 *
 * <p>cause 链保留每个候选最后一次异常,便于上游诊断;
 * 调用方(LlmDraftStrategy 等)catch Exception 后自动落到各自的 stub fallback。</p>
 */
public class FallbackException extends RuntimeException {

    private final transient List<Throwable> candidateCauses;

    public FallbackException(String message, List<Throwable> causes) {
        super(message, causes == null || causes.isEmpty() ? null : causes.get(causes.size() - 1));
        this.candidateCauses = causes == null ? List.of() : List.copyOf(causes);
    }

    public List<Throwable> getCandidateCauses() {
        return candidateCauses;
    }
}
