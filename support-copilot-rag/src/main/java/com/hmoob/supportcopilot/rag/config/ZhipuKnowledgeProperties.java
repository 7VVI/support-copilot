package com.hmoob.supportcopilot.rag.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 智谱知识库检索配置。绑定前缀 agent.rag.zhipu。
 *
 * <p>用 @ConfigurationProperties 而非 flat @Value,因为 knowledgeIds 是 List。
 * 默认值参考智谱 API 文档常见用法,业务方按需覆盖。</p>
 */
@Data
@ConfigurationProperties(prefix = "agent.rag.zhipu")
public class ZhipuKnowledgeProperties {

    /** 智谱 API key(必填,空时 retriever 内部返回空列表) */
    private String apiKey;
    /** API 基础地址 */
    private String baseUrl = "https://open.bigmodel.cn/api/llm-application/open/knowledge";
    /** 知识库 ID 列表(flat,不区分 domain) */
    private List<String> knowledgeIds = new ArrayList<>();
    /** 召回 top_k */
    private int topK = 5;
    /** 返回 top_n */
    private int topN = 5;
    /** 召回方法:0=混合,1=向量,2=关键词 */
    private String recallMethod = "mixed";
    /** 向量召回占比(0.0~1.0) */
    private double recallRatio = 80;
    /** 是否 rerank */
    private boolean rerankStatus = false;
    /** 建立 TCP 连接的超时(ms)。默认 2s:智谱域名 DNS+TLS 通常 <500ms,2s 是宽裕上限。 */
    private int connectTimeoutMs = 2000;
    /**
     * 读超时(ms),从发送请求到收到完整响应的最大等待。默认 5s:
     * /retrieve 检索 + rerank 正常 1-3s,5s 上限覆盖偶发抖动。超时直接走降级空列表。
     */
    private int readTimeoutMs = 5000;
}
