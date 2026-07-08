package com.hmoob.supportcopilot.graph.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Graph 检索相关配置,绑定 agent.graph.retrieval 前缀。
 *
 * <p>子结构:</p>
 * <ul>
 *   <li>{@link Simhash} — 第二层内容指纹去重配置</li>
 *   <li>{@link MultiQuery} — 多查询展开配置</li>
 * </ul>
 */
@Data
@ConfigurationProperties(prefix = "agent.graph.retrieval")
public class GraphRetrievalProperties {

    /** 检索线程池大小,应 >= multiQuery.count * 2 才不会饿死 */
    private int poolSize = 8;

    /** 单一总超时(ms),覆盖所有 RAG + Web future */
    private long timeoutMs = 10000;

    /** 是否启用 WebSearch 与 RAG 并行 */
    private boolean parallelEnabled = true;

    /** 去重后保留的最大 chunk 数 */
    private int mergeTopK = 10;

    private Simhash simhash = new Simhash();

    private MultiQuery multiQuery = new MultiQuery();

    @Data
    public static class Simhash {
        /** 是否启用第二层内容指纹去重 */
        private boolean enabled = true;
        /** 汉明距离阈值,distance < threshold 视为重复(即 threshold=3 时 distance 0/1/2 合并,3 保留) */
        private int threshold = 3;
    }

    @Data
    public static class MultiQuery {
        /** 是否启用多查询展开(false 时行为同单查询路径) */
        private boolean enabled = true;
        /** 子查询数量(含 primary) */
        private int count = 3;
        /** 展开 LLM 温度 */
        private double temperature = 0.2;
    }
}
