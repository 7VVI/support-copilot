package com.hmoob.supportcopilot.graph.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * graph 模块专用线程池:用于 ParallelRetrievalNode 内部并发调用 RAG / WebSearch。
 *
 * <p>命名 graph-retrieval-N,便于线程 dump 定位。容器关闭时由 destroyMethod
 * 触发 shutdown。</p>
 */
@Configuration
public class GraphExecutorConfiguration {

    @Bean(destroyMethod = "shutdown")
    public ExecutorService graphRetrievalExecutor(
            @Value("${agent.graph.retrieval.pool-size:8}") int poolSize) {
        CustomizableThreadFactory tf = new CustomizableThreadFactory("graph-retrieval-");
        tf.setDaemon(true);
        return Executors.newFixedThreadPool(poolSize, tf);
    }
}
