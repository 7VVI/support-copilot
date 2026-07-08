package com.hmoob.supportcopilot.rag.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ComponentScan;

@AutoConfiguration
@ComponentScan(basePackages = "com.hmoob.supportcopilot.rag")
@EnableConfigurationProperties(ZhipuKnowledgeProperties.class)
public class RagAutoConfiguration {
}
