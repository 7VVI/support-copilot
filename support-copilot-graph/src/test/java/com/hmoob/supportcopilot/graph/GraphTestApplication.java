package com.hmoob.supportcopilot.graph;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;

/**
 * Minimal Spring Boot entry point for graph-module integration tests.
 *
 * <p>{@code support-copilot-graph} has no production {@code @SpringBootApplication}
 * (the real one lives in {@code support-copilot-web}). This class bootstraps a
 * trimmed-down context that pulls in every module's {@code @AutoConfiguration}
 * (intent/rag/search/reflection/graph) and excludes Milvus (M3 fix).</p>
 *
 * <p>Lives in {@code src/test/java} so it never ships in the jar.</p>
 */
@SpringBootApplication(scanBasePackages = "com.hmoob.supportcopilot")
@EntityScan(basePackages = "com.hmoob.supportcopilot")
class GraphTestApplication {
}
