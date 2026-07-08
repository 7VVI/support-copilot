package com.hmoob.supportcopilot.graph.dto;

import cn.hutool.core.collection.CollUtil;

import java.util.List;

/**
 * QueryRewriteNode 的 LLM 输出契约。
 *
 * <p>{@code primary} 写入 {@code REWRITTEN_QUERY} 状态(向后兼容);
 * {@code queries} 写入 {@code REWRITTEN_QUERIES} 状态,且 {@code queries.get(0)} 必须等于 {@code primary}。</p>
 *
 * <p><b>空值兜底:</b>当 LLM 返回的 JSON 省略 {@code queries} 字段时,Jackson 会把 {@code queries}
 * 反序列化为 {@code null}。紧凑构造器在此时把它归一化为 {@link List#of()},避免下游
 * {@code new ArrayList<>(null)} 抛 NPE。</p>
 *
 * @param primary 主改写,用于单查询降级路径和日志
 * @param queries 含 primary 在内的 N 条子查询
 */
public record RewriteResult(
        String primary,
        List<String> queries
) {
    public RewriteResult {
        if (CollUtil.isEmpty(queries)) {
            queries = List.of();
        }
    }
}
