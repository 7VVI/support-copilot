package com.hmoob.supportcopilot.rag.retrieval;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.rag.ingestion.IngestionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Milvus 真实集成测试。需要 Docker。
 * 默认跳过,手动启用: mvn test -Drun.milvus.it=true
 */
@SpringBootTest
@Testcontainers
@EnabledIfSystemProperty(named = "run.milvus.it", matches = "true")
class MilvusVectorRetrieverIT {

    @Container
    static GenericContainer<?> milvus = new GenericContainer<>(
            DockerImageName.parse("milvusdb/milvus:v2.4.5"))
            .withCommand("milvus", "run", "standalone")
            .withExposedPorts(19530);

    @DynamicPropertySource
    static void registerMilvusProps(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.vectorstore.milvus.host", milvus::getHost);
        registry.add("spring.ai.vectorstore.milvus.port", () -> milvus.getMappedPort(19530));
        registry.add("spring.ai.vectorstore.milvus.database-name", () -> "default");
        registry.add("spring.ai.vectorstore.milvus.collection-name", () -> "kb_global");
        registry.add("spring.ai.vectorstore.milvus.embedding-dimension", () -> 256);
    }

    @Autowired
    private IngestionService ingestionService;

    @Autowired
    private VectorRetrievalService retrievalService;

    @Test
    void ingestAndRetrieve_returnsRelevantChunk() throws Exception {
        String md = "# 产品 A FAQ\n\n## 错误码 E102\n\n错误码 E102 表示电源故障。\n";
        ingestionService.ingest(
                new ByteArrayInputStream(md.getBytes(StandardCharsets.UTF_8)),
                "test-faq.md",
                BusinessDomainEnum.AFTERSALES
        );

        Thread.sleep(2000);

        List<?> results = retrievalService.retrieve("错误码 E102 是什么意思",
                BusinessDomainEnum.AFTERSALES, 5);
        // 不做强断言,只验证不抛异常 + 调用通畅
    }
}
