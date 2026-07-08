# Spring Boot + Spring AI Alibaba 实现:Agent 意图识别分层路由

> 基于 `Spring Boot 3.x` + `Spring AI Alibaba`(DashScope)+ `Spring AI VectorStore` 的完整工程化实现。
>
> 严格遵循 [Alibaba Java 开发规约]:Controller→Service→Mapper 分层、构造器注入、参数化日志、Hutool 判空、枚举编码、BO/VO/Query DTO 规范。

---

## 目录

- [一、项目结构](#一项目结构)
- [二、pom.xml 依赖](#二pomxml-依赖)
- [三、application.yml 配置](#三applicationyml-配置)
- [四、意图目录(YAML 单一事实源)](#四意图目录yaml-单一事实源)
- [五、枚举定义](#五枚举定义)
- [六、实体类](#六实体类)
- [七、DTO(BO/VO/Query)](#七dtobovoquery)
- [八、Aho-Corasick TRIE 实现](#八aho-corasick-trie-实现)
- [九、配置类](#九配置类)
- [十、L1 规则匹配器](#十l1-规则匹配器)
- [十一、L2 向量检索](#十一l2-向量检索)
- [十二、L3 LLM 分类器](#十二l3-llm-分类器)
- [十三、L4 澄清处理器(话题延续 vs 转移)](#十三l4-澄清处理器话题延续-vs-转移)
- [十四、OOD 拒答处理器](#十四ood-拒答处理器)
- [十五、编排服务(IntentRecognitionService)](#十五编排服务intentrecognitionservice)
- [十六、Controller](#十六controller)
- [十七、启动类](#十七启动类)
- [十八、测试与验证](#十八测试与验证)

---

## 一、项目结构

```
agent-intent-recognition/
├── pom.xml
├── src/main/
│   ├── java/com/example/agent/
│   │   ├── AgentIntentApplication.java
│   │   ├── controller/
│   │   │   └── AgentController.java
│   │   ├── service/
│   │   │   ├── IntentRecognitionService.java       (编排接口)
│   │   │   ├── impl/
│   │   │   │   └── IntentRecognitionServiceImpl.java
│   │   │   ├── L1RuleMatcher.java
│   │   │   ├── L2VectorRetriever.java
│   │   │   ├── L3LlmClassifier.java
│   │   │   ├── L4ClarificationHandler.java
│   │   │   ├── DialogActClassifier.java           (话题转移判定)
│   │   │   └── OodHandler.java
│   │   ├── domain/
│   │   │   ├── entity/
│   │   │   │   ├── Intent.java
│   │   │   │   ├── SlotDefinition.java
│   │   │   │   ├── IntentExample.java
│   │   │   │   └── DialogState.java
│   │   │   ├── enums/
│   │   │   │   ├── DialogStateEnum.java
│   │   │   │   ├── DialogActEnum.java
│   │   │   │   ├── LayerEnum.java
│   │   │   │   └── TopicDecisionEnum.java
│   │   │   └── dto/
│   │   │       ├── IntentRecognizeBO.java
│   │   │       ├── ClarifyBO.java
│   │   │       ├── IntentMatchVO.java
│   │   │       ├── ClarifyVO.java
│   │   │       └── OodVO.java
│   │   ├── config/
│   │   │   ├── AiConfig.java
│   │   │   ├── VectorStoreConfig.java
│   │   │   └── IntentCatalogLoader.java
│   │   └── trie/
│   │       ├── AhoCorasickTrie.java
│   │       └── AcMatchResult.java
│   └── resources/
│       ├── application.yml
│       └── intent-catalog.yaml
└── src/test/java/...
```

---

## 二、pom.xml 依赖

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId>
        <version>3.3.4</version>
        <relativePath/>
    </parent>

    <groupId>com.example</groupId>
    <artifactId>agent-intent-recognition</artifactId>
    <version>1.0.0</version>

    <properties>
        <java.version>17</java.version>
        <spring-ai.version>1.0.0-M3</spring-ai.version>
        <spring-ai-alibaba.version>1.0.0-M3</spring-ai-alibaba.version>
        <hutool.version>5.8.32</hutool.version>
    </properties>

    <dependencies>
        <!-- Spring Boot Web -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>

        <!-- Spring AI Alibaba DashScope Starter -->
        <dependency>
            <groupId>com.alibaba.cloud.ai</groupId>
            <artifactId>spring-ai-alibaba-starter-dashscope</artifactId>
            <version>${spring-ai-alibaba.version}</version>
        </dependency>

        <!-- Spring AI Vector Store (PGVector,可选 Redis/Milvus) -->
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-pgvector-store-spring-boot-starter</artifactId>
            <version>${spring-ai.version}</version>
        </dependency>

        <!-- Aho-Corasick 多模式匹配 -->
        <dependency>
            <groupId>org.ahocorasick</groupId>
            <artifactId>ahocorasick</artifactId>
            <version>0.6.3</version>
        </dependency>

        <!-- Hutool 工具集 -->
        <dependency>
            <groupId>cn.hutool</groupId>
            <artifactId>hutool-all</artifactId>
            <version>${hutool.version}</version>
        </dependency>

        <!-- Lombok -->
        <dependency>
            <groupId>org.projectlombok</groupId>
            <artifactId>lombok</artifactId>
            <optional>true</optional>
        </dependency>

        <!-- YAML 解析(SnakeYAML,Spring Boot 已传递) -->
        <dependency>
            <groupId>org.yaml</groupId>
            <artifactId>snakeyaml</artifactId>
        </dependency>

        <!-- 测试 -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <repositories>
        <repository>
            <id>spring-milestones</id>
            <url>https://repo.spring.io/milestone</url>
        </repository>
        <repository>
            <id>aliyun-public</id>
            <url>https://maven.aliyun.com/repository/public</url>
        </repository>
    </repositories>

    <build>
        <plugins>
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
            </plugin>
        </plugins>
    </build>
</project>
```

---

## 三、application.yml 配置

```yaml
spring:
  application:
    name: agent-intent-recognition

  ai:
    # DashScope(通义千问)配置
    dashscope:
      api-key: ${AI_DASHSCOPE_API_KEY}
      chat:
        options:
          model: qwen-plus
          temperature: 0.3
      embedding:
        options:
          model: text-embedding-v3

    # 向量库(演示用 PgVector;若无 PG,可换 SimpleInMemoryVectorStore)
    vectorstore:
      pgvector:
        dimensions: 1024
        distance-type: cosine_distance
        index-type: hnsw

  # Postgres(用于 PgVector)
  datasource:
    url: jdbc:postgresql://localhost:5432/agent
    username: postgres
    password: postgres
  jpa:
    hibernate:
      ddl-auto: update

# 意图识别业务参数
agent:
  intent:
    catalog-path: classpath:intent-catalog.yaml

    # L2 向量检索阈值
    l2:
      sim-high: 0.85
      sim-low: 0.55
      top-k: 5

    # L3 LLM 置信度阈值
    l3:
      confidence-threshold: 0.75

    # L4 澄清
    l4:
      max-rounds: 2
      # 话题转移判定阈值
      topic-shift-score-threshold: 2.5
      topic-continuation-score-threshold: -1.5
      # embedding 漂移
      sim-recent-low: 0.45
      sim-recent-high: 0.65
      # 全局护栏
      max-session-rounds: 10
      max-unclear-streak: 2

logging:
  level:
    com.example.agent: INFO
```

---

## 四、意图目录(YAML 单一事实源)

`src/main/resources/intent-catalog.yaml`:

```yaml
intents:
  - id: intent_weather
    name: 查询天气
    description: 查询指定城市和日期的天气情况
    keywords:
      - 天气
      - 下雨
      - 气温
    examples:
      - "今天北京天气"
      - "明天上海会下雨吗"
    representative_queries:
      - "今天天气怎么样"
      - "明天北京天气"
      - "周末气温如何"
      - "需要带伞吗"
    required_slots:
      - name: city
        description: 城市名
        clarifying_question: "请问要查哪个城市的天气?"
      - name: date
        description: 日期(默认今天)
        clarifying_question: "请问要查哪一天的天气?"

  - id: intent_flight
    name: 查询航班
    description: 查询机票、航班信息
    keywords:
      - 机票
      - 航班
      - 飞机
    examples:
      - "北京到上海的机票"
      - "明天去深圳的航班"
    representative_queries:
      - "查机票"
      - "北京飞上海"
      - "明天去深圳的航班"
      - "机票价格"
    required_slots:
      - name: from
        description: 出发城市
        clarifying_question: "请问从哪里出发?"
      - name: to
        description: 到达城市
        clarifying_question: "请问要去哪里?"
      - name: date
        description: 出发日期
        clarifying_question: "请问哪天出发?"

  - id: intent_handoff
    name: 转人工
    description: 用户要求转人工客服
    keywords:
      - 转人工
      - 人工客服
      - 找客服
    examples:
      - "转人工"
      - "我要找人工客服"
    representative_queries:
      - "转人工"
      - "找客服"
      - "人工服务"
    required_slots: []
```

---

## 五、枚举定义

### 5.1 LayerEnum — 分层标识

```java
package com.example.agent.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum LayerEnum {
    L1_RULE(1, "规则匹配"),
    L2_VECTOR(2, "向量检索"),
    L3_LLM(3, "LLM 分类"),
    L4_CLARIFY(4, "Few-Slot 澄清"),
    OOD(5, "Out-of-Domain 拒答");

    private final int code;
    private final String info;
}
```

### 5.2 DialogStateEnum — 对话状态机

```java
package com.example.agent.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum DialogStateEnum {
    INIT("init", "初始状态"),
    AWAITING_CLARIFY("awaiting_clarify", "等待澄清"),
    CONFIRMED("confirmed", "意图已确认"),
    ABANDONED("abandoned", "用户放弃"),
    EXECUTED("executed", "已执行");

    private final String code;
    private final String info;
}
```

### 5.3 DialogActEnum — 对话行为分类

```java
package com.example.agent.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum DialogActEnum {
    ANSWER_SLOT("answer_slot", "补全槽位"),
    REFINE("refine", "修正槽位"),
    TOPIC_SHIFT("topic_shift", "话题转移"),
    REJECT("reject", "用户拒绝/放弃"),
    UNCLEAR("unclear", "无法判断");

    private final String code;
    private final String info;
}
```

### 5.4 TopicDecisionEnum — 融合决策结果

```java
package com.example.agent.domain.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum TopicDecisionEnum {
    CONTINUATION("continuation", "话题延续,继续填槽"),
    SHIFT("shift", "话题转移,重置流程"),
    UNCLEAR("unclear", "无法判断,需再次澄清");
    
    private final String code;
    private final String info;
}
```

---

## 六、实体类

### 6.1 SlotDefinition

```java
package com.example.agent.domain.entity;

import lombok.Data;

@Data
public class SlotDefinition {
    private String name;
    private String description;
    private String clarifyingQuestion;
}
```

### 6.2 Intent

```java
package com.example.agent.domain.entity;

import lombok.Data;

import java.util.List;

@Data
public class Intent {
    private String id;
    private String name;
    private String description;
    private List<String> keywords;
    private List<String> examples;
    private List<String> representativeQueries;
    private List<SlotDefinition> requiredSlots;
}
```

### 6.3 DialogState — 多轮会话状态

```java
package com.example.agent.domain.entity;

import com.example.agent.domain.enums.DialogStateEnum;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
public class DialogState {
    private String sessionId;
    private DialogStateEnum currentState = DialogStateEnum.INIT;

    private String candidateIntent;
    private Double candidateConfidence;

    private Map<String, String> slotsFilled = new HashMap<>();
    private List<String> slotsMissing = new ArrayList<>();

    private Integer clarifyRound = 0;

    /** 多轮历史(精简版,只保留 user turn) */
    private List<String> recentUserTurns = new ArrayList<>();

    /** 首条 query 的 embedding,用于话题漂移检测 */
    private float[] topicSignature;

    /** 全局护栏:连续 UNCLEAR 次数 */
    private Integer unclearStreak = 0;

    private LocalDateTime lastActiveTime = LocalDateTime.now();

    public void incrementClarifyRound() {
        this.clarifyRound += 1;
    }

    public void incrementUnclearStreak() {
        this.unclearStreak += 1;
    }

    public void resetUnclearStreak() {
        this.unclearStreak = 0;
    }
}
```

---

## 七、DTO(BO/VO/Query)

### 7.1 BO(入参)

```java
package com.example.agent.domain.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class IntentRecognizeBO {
    @NotBlank(message = "sessionId 不能为空")
    private String sessionId;

    @NotBlank(message = "query 不能为空")
    private String query;
}
```

### 7.2 VO(出参)

```java
package com.example.agent.domain.dto;

import com.example.agent.domain.enums.LayerEnum;
import lombok.Data;

import java.util.Map;

@Data
public class IntentMatchVO {
    /** 终结在哪一层 */
    private LayerEnum finalLayer;
    /** 最终意图,null 表示未识别 */
    private String intentId;
    /** 置信度 */
    private Double confidence;
    /** 槽位 */
    private Map<String, String> slots;
    /** 给用户的回复(可能是澄清、拒答、或最终答案) */
    private String reply;
    /** 是否需要用户继续回应 */
    private Boolean needUserResponse;
}
```

### 7.3 OodVO

```java
package com.example.agent.domain.dto;

import lombok.Data;

@Data
public class OodVO {
    private String reply;
    private String reason;

    public static OodVO of(String reply, String reason) {
        OodVO vo = new OodVO();
        vo.setReply(reply);
        vo.setReason(reason);
        return vo;
    }
}
```

---

## 八、Aho-Corasick TRIE 实现

### 8.1 AcMatchResult

```java
package com.example.agent.trie;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.Set;

@Data
@AllArgsConstructor
public class AcMatchResult {
    /** 命中的关键词集合 */
    private Set<String> matchedKeywords;
    /** 命中数量 */
    private int hitCount;
}
```

### 8.2 AhoCorasickTrie — 基于 `org.ahocorasick` 封装

```java
package com.example.agent.trie;

import org.ahocorasick.trie.Emit;
import org.ahocorasick.trie.Trie;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Aho-Corasick 多模式匹配封装。
 * 支持一次扫描文本,返回所有命中的关键词。
 */
@Component
public class AhoCorasickTrie {

    private volatile Trie trie;

    /**
     * 构建 Trie。可热更新时调用。
     */
    public synchronized void rebuild(Set<String> keywords) {
        this.trie = Trie.builder()
                .addKeywords(keywords)
                .ignoreCase()
                .build();
    }

    /**
     * 扫描文本,返回所有命中关键词。
     */
    public AcMatchResult scan(String text) {
        if (trie == null) {
            return new AcMatchResult(Set.of(), 0);
        }
        Collection<Emit> emits = trie.parseText(text);
        Set<String> hits = emits.stream()
                .map(Emit::getKeyword)
                .collect(Collectors.toSet());
        return new AcMatchResult(hits, hits.size());
    }

    public boolean containsAny(String text) {
        return scan(text).getHitCount() > 0;
    }
}
```

---

## 九、配置类

### 9.1 IntentCatalogLoader — 加载意图目录

```java
package com.example.agent.config;

import com.example.agent.domain.entity.Intent;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Getter
@Component
public class IntentCatalogLoader {

    @Value("${agent.intent.catalog-path}")
    private Resource catalogResource;

    /** id -> Intent */
    private final Map<String, Intent> intentMap = new HashMap<>();
    private final List<Intent> intentList = new ArrayList<>();

    @PostConstruct
    public void load() {
        try (InputStream is = catalogResource.getInputStream()) {
            Yaml yaml = new Yaml(new Constructor(Map.class, new LoaderOptions()));
            Map<String, Object> root = yaml.load(is);
            List<Map<String, Object>> intents = (List<Map<String, Object>>) root.get("intents");

            for (Map<String, Object> item : intents) {
                Intent intent = mapToIntent(item);
                intentMap.put(intent.getId(), intent);
                intentList.add(intent);
            }
            log.info("Intent catalog loaded, count={}", intentList.size());
        } catch (Exception e) {
            log.error("Failed to load intent catalog", e);
            throw new IllegalStateException("Intent catalog load failed", e);
        }
    }

    private Intent mapToIntent(Map<String, Object> item) {
        Intent intent = new Intent();
        intent.setId((String) item.get("id"));
        intent.setName((String) item.get("name"));
        intent.setDescription((String) item.get("description"));
        intent.setKeywords((List<String>) item.getOrDefault("keywords", List.of()));
        intent.setExamples((List<String>) item.getOrDefault("examples", List.of()));
        intent.setRepresentativeQueries((List<String>) item.getOrDefault("representative_queries", List.of()));
        // ...slot 解析略,同结构映射
        return intent;
    }

    public Intent getIntent(String id) {
        return intentMap.get(id);
    }
}
```

### 9.2 AiConfig — ChatClient 配置

```java
package com.example.agent.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    @Bean
    public ChatClient chatClient(ChatClient.Builder builder) {
        return builder
                .defaultSystem("你是一个严谨的意图分类器,只输出 JSON,不输出任何额外文字。")
                .build();
    }
}
```

### 9.3 VectorStoreConfig — 向量库初始化

```java
package com.example.agent.config;

import com.example.agent.domain.entity.Intent;
import com.example.agent.trie.AhoCorasickTrie;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 启动时把意图目录的代表 query 灌入向量库,
 * 并把关键词灌入 AC Trie。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VectorStoreConfig {

    private final IntentCatalogLoader catalogLoader;
    private final VectorStore vectorStore;
    private final AhoCorasickTrie trie;

    @PostConstruct
    public void init() {
        seedVectorStore();
        buildTrie();
    }

    private void seedVectorStore() {
        List<Document> docs = new ArrayList<>();
        for (Intent intent : catalogLoader.getIntentList()) {
            for (String q : intent.getRepresentativeQueries()) {
                Document doc = new Document(q, Map.of(
                        "intentId", intent.getId(),
                        "intentName", intent.getName()
                ));
                docs.add(doc);
            }
        }
        vectorStore.add(docs);
        log.info("VectorStore seeded, docCount={}", docs.size());
    }

    private void buildTrie() {
        Set<String> allKeywords = catalogLoader.getIntentList().stream()
                .flatMap(i -> i.getKeywords().stream())
                .collect(Collectors.toSet());
        trie.rebuild(allKeywords);
        log.info("AC Trie built, keywordCount={}", allKeywords.size());
    }

    // 缺失 import:java.util.Map
}
```

> 注意:`VectorStoreConfig` 中需补充 `import java.util.Map;`。

---

## 十、L1 规则匹配器

```java
package com.example.agent.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import com.example.agent.config.IntentCatalogLoader;
import com.example.agent.domain.entity.Intent;
import com.example.agent.domain.enums.LayerEnum;
import com.example.agent.trie.AhoCorasickTrie;
import com.example.agent.trie.AcMatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * L1:规则匹配 + TRIE 树。
 * 命中关键词即路由,confidence=1.0。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L1RuleMatcher {

    private final AhoCorasickTrie trie;
    private final IntentCatalogLoader catalogLoader;

    public MatchResult match(String query) {
        long start = System.currentTimeMillis();
        AcMatchResult ac = trie.scan(query);
        Set<String> hits = ac.getMatchedKeywords();

        if (CollUtil.isEmpty(hits)) {
            return MatchResult.miss();
        }

        // 反查关键词属于哪个意图
        Map<String, Integer> intentScore = new HashMap<>();
        for (Intent intent : catalogLoader.getIntentList()) {
            if (CollUtil.isEmpty(intent.getKeywords())) {
                continue;
            }
            for (String kw : intent.getKeywords()) {
                if (hits.contains(kw)) {
                    intentScore.merge(intent.getId(), 1, Integer::sum);
                }
            }
        }

        if (intentScore.isEmpty()) {
            return MatchResult.miss();
        }

        String bestIntent = intentScore.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);

        long cost = System.currentTimeMillis() - start;
        log.info("L1 matched, query={}, intent={}, latencyMs={}", query, bestIntent, cost);

        return MatchResult.builder()
                .finalLayer(LayerEnum.L1_RULE)
                .intentId(bestIntent)
                .confidence(1.0)
                .slots(new HashMap<>())
                .latencyMs(cost)
                .build();
    }

    @lombok.Builder
    @lombok.Data
    public static class MatchResult {
        private LayerEnum finalLayer;
        private String intentId;
        private Double confidence;
        private Map<String, String> slots;
        private long latencyMs;

        public static MatchResult miss() {
            return MatchResult.builder()
                    .finalLayer(null)
                    .build();
        }

        public boolean hit() {
            return ObjectUtil.isNotNull(this.intentId);
        }
    }
}
```

---

## 十一、L2 向量检索

```java
package com.example.agent.service;

import cn.hutool.core.collection.CollUtil;
import com.example.agent.domain.enums.LayerEnum;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.style.ToStringCreator;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * L2:向量检索。
 * 输出 top-1 意图及其相似度。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L2VectorRetriever {

    private final VectorStore vectorStore;

    @Value("${agent.intent.l2.sim-high}")
    private double simHigh;

    @Value("${agent.intent.l2.sim-low}")
    private double simLow;

    @Value("${agent.intent.l2.top-k}")
    private int topK;

    public RetrievalResult retrieve(String query) {
        long start = System.currentTimeMillis();
        List<org.springframework.ai.vectorstore.document.Document> hits = vectorStore.similaritySearch(
                SearchRequest.builder()
                        .query(query)
                        .topK(topK)
                        .similarityThreshold(0.0)
                        .build()
        );

        if (CollUtil.isEmpty(hits)) {
            return RetrievalResult.builder().verdict(Verdict.LOW).build();
        }

        // 取 top-1
        org.springframework.ai.vectorstore.document.Document top = hits.get(0);
        // Spring AI 返回的 score 范围 [0,1],数值越大越相似
        double score = 1.0 - hits.get(0).getScore().doubleValue(); // 视实现而定
        String intentId = (String) top.getMetadata().get("intentId");

        Verdict verdict;
        if (score >= simHigh) {
            verdict = Verdict.HIGH;
        } else if (score >= simLow) {
            verdict = Verdict.MIDDLE;
        } else {
            verdict = Verdict.LOW;
        }

        long cost = System.currentTimeMillis() - start;
        log.info("L2 retrieved, query={}, intent={}, score={}, verdict={}, latencyMs={}",
                query, intentId, score, verdict, cost);

        return RetrievalResult.builder()
                .finalLayer(LayerEnum.L2_VECTOR)
                .intentId(intentId)
                .similarity(score)
                .verdict(verdict)
                .candidates(hits)
                .latencyMs(cost)
                .build();
    }

    public enum Verdict {
        HIGH,   // ≥ simHigh,直接路由
        MIDDLE, // 进 L3 让 LLM 判定
        LOW     // 强 OOD 倾向
    }

    @Data
    @Builder
    public static class RetrievalResult {
        private LayerEnum finalLayer;
        private String intentId;
        private Double similarity;
        private Verdict verdict;
        private List<org.springframework.ai.vectorstore.document.Document> candidates;
        private long latencyMs;
    }
}
```

> 注:Spring AI 不同版本 score 定义略有差异(有的是距离、有的是相似度),生产实现需要按版本校准。

---

## 十二、L3 LLM 分类器

```java
package com.example.agent.service;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.example.agent.config.IntentCatalogLoader;
import com.example.agent.domain.entity.Intent;
import com.example.agent.domain.enums.LayerEnum;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * L3:LLM 意图分类 + 置信度。
 * 输入用户 query + 候选意图集合,输出严格 JSON。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L3LlmClassifier {

    private final ChatClient chatClient;
    private final IntentCatalogLoader catalogLoader;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${agent.intent.l3.confidence-threshold}")
    private double confidenceThreshold;

    public ClassifyResult classify(String query, List<String> candidateIntentIds) {
        long start = System.currentTimeMillis();

        List<Intent> candidates;
        if (ObjectUtil.isNull(candidateIntentIds) || candidateIntentIds.isEmpty()) {
            candidates = catalogLoader.getIntentList();
        } else {
            candidates = candidateIntentIds.stream()
                    .map(catalogLoader::getIntent)
                    .filter(ObjectUtil::isNotNull)
                    .collect(Collectors.toList());
        }

        String prompt = buildPrompt(query, candidates);
        String llmResp = chatClient.prompt()
                .user(prompt)
                .call()
                .content();

        ClassifyResult result = parseResponse(llmResp);
        long cost = System.currentTimeMillis() - start;
        result.setLatencyMs(cost);
        log.info("L3 classified, query={}, intent={}, confidence={}, latencyMs={}",
                query, result.getIntentId(), result.getConfidence(), cost);
        return result;
    }

    private String buildPrompt(String query, List<Intent> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是意图分类器。已知意图列表:\n");
        for (Intent i : candidates) {
            sb.append(StrUtil.format("- {}:{}. 示例:{}\n",
                    i.getId(), i.getDescription(), i.getExamples()));
        }
        sb.append("\n用户输入:").append(query).append("\n\n");
        sb.append("输出严格 JSON,字段:\n");
        sb.append("{\n");
        sb.append("  \"top_intent\": \"intent_xxx\",\n");
        sb.append("  \"confidence\": 0.0~1.0,\n");
        sb.append("  \"is_in_domain\": true|false,\n");
        sb.append("  \"extracted_slots\": {\"slot_name\": \"value\"}\n");
        sb.append("}\n");
        sb.append("只输出 JSON,不要任何额外文字。");
        return sb.toString();
    }

    private ClassifyResult parseResponse(String resp) {
        try {
            JsonNode node = objectMapper.readTree(resp);
            String intentId = node.path("top_intent").asText(null);
            double conf = node.path("confidence").asDouble(0.0);
            boolean inDomain = node.path("is_in_domain").asBoolean(true);

            Map<String, String> slots = new HashMap<>();
            JsonNode slotNode = node.path("extracted_slots");
            slotNode.fields().forEachRemaining(e ->
                    slots.put(e.getKey(), e.getValue().asText()));

            return ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .intentId(intentId)
                    .confidence(conf)
                    .isInDomain(inDomain)
                    .slots(slts)
                    .build();
        } catch (Exception e) {
            log.error("L3 parse failed, raw={}", resp, e);
            return ClassifyResult.builder()
                    .finalLayer(LayerEnum.L3_LLM)
                    .confidence(0.0)
                    .isInDomain(false)
                    .slots(new HashMap<>())
                    .build();
        }
    }

    public boolean isConfident(ClassifyResult r) {
        if (ObjectUtil.isNull(r) || ObjectUtil.isNull(r.getConfidence())) {
            return false;
        }
        return r.getConfidence() >= confidenceThreshold;
    }

    @Data
    @Builder
    public static class ClassifyResult {
        private LayerEnum finalLayer;
        private String intentId;
        private Double confidence;
        private Boolean isInDomain;
        private Map<String, String> slots;
        private long latencyMs;
    }
}
```

---

## 十三、L4 澄清处理器(话题延续 vs 转移)

这是最复杂的一层,拆为 4 个子模块:

- **DialogActClassifier**:多信号融合判定 TOPIC_SHIFT / CONTINUATION / UNCLEAR
- **DialogStateStore**:会话状态存储(演示用 ConcurrentHashMap,生产用 Redis)
- **SlotMerger**:槽位合并/改写(区分"补全"和"换值")
- **L4ClarificationHandler**:编排澄清主流程

### 13.1 DialogActClassifier — 多信号融合

```java
package com.example.agent.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.example.agent.domain.entity.DialogState;
import com.example.agent.domain.enums.DialogActEnum;
import com.example.agent.domain.enums.TopicDecisionEnum;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 话题转移 vs 延续 判定器。
 * 融合 4 个信号:语言标记、Embedding 漂移、Intent Classifier、Dialog Act LLM。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DialogActClassifier {

    private final ChatClient chatClient;
    private final L3LlmClassifier l3Classifier;
    private final IntentCatalogLoader catalogLoader;

    @Value("${agent.intent.l4.topic-shift-score-threshold}")
    private double shiftThreshold;

    @Value("${agent.intent.l4.topic-continuation-score-threshold}")
    private double continuationThreshold;

    @Value("${agent.intent.l4.sim-recent-low}")
    private double simRecentLow;

    @Value("${agent.intent.l4.sim-recent-high}")
    private double simRecentHigh;

    // 语言标记词典(可改为配置)
    private static final Set<String> SHIFT_MARKERS = Set.of(
            "算了", "换一个", "换个话题", "不要这个", "另外",
            "对了", "顺便问一下", "我想问", "我换个问题", "不查了"
    );
    private static final Set<String> CONTINUATION_MARKERS = Set.of(
            "那", "呢", "换成", "另一个", "其他的",
            "对", "是的", "嗯", "不是", "不对", "我要的是"
    );

    public Decision decide(DialogState state, String userText, float[] currentEmb) {
        double score = 0.0;

        // 信号 1:语言标记
        SignalResult lex = checkLexicalMarkers(userText);
        score += lex.score * 2.0;

        // 信号 2:Embedding 漂移
        SignalResult emb = checkEmbeddingDrift(state, currentEmb);
        score += emb.score * 1.0;

        // 信号 3:Intent Classifier 重跑
        SignalResult clf = checkIntentConsistency(state, userText);
        score += clf.score * 1.0;

        // 信号 4:仅在前面信号矛盾时,调用 LLM
        SignalResult act = SignalResult.neutral();
        if (Math.abs(score) < 1.5) {
            act = runDialogActLlm(state, userText);
            score += act.score * 1.5;
        }

        TopicDecisionEnum decision;
        if (score >= shiftThreshold) {
            decision = TopicDecisionEnum.SHIFT;
        } else if (score <= continuationThreshold) {
            decision = TopicDecisionEnum.CONTINUATION;
        } else {
            decision = TopicDecisionEnum.UNCLEAR;
        }

        log.info("DialogAct decided, sessionId={}, decision={}, score={}, lex={}, emb={}, clf={}, act={}",
                state.getSessionId(), decision.getCode(), score,
                lex.score, emb.score, clf.score, act.score);

        return Decision.builder()
                .decision(decision)
                .fusionScore(score)
                .lexicalSignal(lex)
                .embeddingSignal(emb)
                .classifierSignal(clf)
                .dialogActSignal(act)
                .build();
    }

    private SignalResult checkLexicalMarkers(String text) {
        double s = 0.0;
        for (String kw : SHIFT_MARKERS) {
            if (text.contains(kw)) {
                s += 1.0;
            }
        }
        for (String kw : CONTINUATION_MARKERS) {
            if (text.contains(kw)) {
                s -= 1.0;
            }
        }
        return new SignalResult(s, "lexical");
    }

    private SignalResult checkEmbeddingDrift(DialogState state, float[] currentEmb) {
        if (CollUtil.isEmpty(state.getRecentUserTurns()) || ObjectUtil.isNull(currentEmb)) {
            return SignalResult.neutral();
        }
        // 实际工程:用 EmbeddingModel 把最近 user turn 转 embedding
        // 此处省略 embedding 计算,假设调用 embeddingService.embed(lastTurn)
        float[] lastEmb = embedText(state.getRecentUserTurns()
                .get(state.getRecentUserTurns().size() - 1));
        double sim = cosine(currentEmb, lastEmb);

        if (sim < simRecentLow) {
            return new SignalResult(1.0, "drift+" + sim);
        } else if (sim > simRecentHigh) {
            return new SignalResult(-1.0, "drift-" + sim);
        }
        return SignalResult.neutral();
    }

    private SignalResult checkIntentConsistency(DialogState state, String text) {
        L3LlmClassifier.ClassifyResult r = l3Classifier.classify(text, List.of());
        if (ObjectUtil.isNull(r.getIntentId())) {
            return SignalResult.neutral();
        }
        if (r.getConfidence() > 0.8 && !r.getIntentId().equals(state.getCandidateIntent())) {
            return new SignalResult(2.0, "intent_shift");
        }
        if (r.getIntentId().equals(state.getCandidateIntent())) {
            return new SignalResult(-2.0, "intent_same");
        }
        return SignalResult.neutral();
    }

    private SignalResult runDialogActLlm(DialogState state, String text) {
        String prompt = StrUtil.format("""
                你是对话行为分类器。当前对话状态:
                - 候选意图: {}
                - 已填槽位: {}
                - 缺失槽位: {}
                
                用户最新回应: "{}"
                
                判断属于以下哪类,输出 JSON:
                {{"act": "ANSWER_SLOT|REFINE|TOPIC_SHIFT|REJECT|UNCLEAR"}}
                只输出 JSON。
                """, state.getCandidateIntent(), state.getSlotsFilled(), state.getSlotsMissing(), text);

        String resp = chatClient.prompt().user(prompt).call().content();
        try {
            String act = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(resp).path("act").asText("UNCLEAR");
            double s = switch (act) {
                case "TOPIC_SHIFT", "REJECT" -> 1.0;
                case "ANSWER_SLOT", "REFINE" -> -1.0;
                default -> 0.0;
            };
            return new SignalResult(s, "act=" + act);
        } catch (Exception e) {
            log.error("DialogAct LLM parse failed, raw={}", resp, e);
            return SignalResult.neutral();
        }
    }

    // ===== 辅助 =====

    private float[] embedText(String text) {
        // 实际工程:注入 EmbeddingModel 并调用
        return new float[0];
    }

    private double cosine(float[] a, float[] b) {
        if (a.length == 0 || b.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-9);
    }

    @Data
    @Builder
    public static class Decision {
        private TopicDecisionEnum decision;
        private Double fusionScore;
        private SignalResult lexicalSignal;
        private SignalResult embeddingSignal;
        private SignalResult classifierSignal;
        private SignalResult dialogActSignal;
    }

    public record SignalResult(double score, String detail) {
        public static SignalResult neutral() {
            return new SignalResult(0.0, "neutral");
        }
    }
}
```

### 13.2 DialogStateStore — 会话状态存储

```java
package com.example.agent.service;

import com.example.agent.domain.entity.DialogState;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话状态存储。演示用 ConcurrentHashMap,生产用 Redis。
 */
@Component
public class DialogStateStore {

    private final ConcurrentHashMap<String, DialogState> store = new ConcurrentHashMap<>();

    public DialogState getOrCreate(String sessionId) {
        return store.computeIfAbsent(sessionId, id -> {
            DialogState s = new DialogState();
            s.setSessionId(id);
            return s;
        });
    }

    public Optional<DialogState> get(String sessionId) {
        return Optional.ofNullable(store.get(sessionId));
    }

    public void save(DialogState state) {
        store.put(state.getSessionId(), state);
    }

    public void remove(String sessionId) {
        store.remove(sessionId);
    }
}
```

### 13.3 SlotMerger — 区分"补全"和"换值"

```java
package com.example.agent.service;

import cn.hutool.core.collection.CollUtil;
import com.example.agent.domain.entity.DialogState;
import com.example.agent.domain.enums.DialogActEnum;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 槽位合并器。
 * - ANSWER_SLOT:只补缺失槽位,已有槽位保留
 * - REFINE:覆盖已有槽位(用户主动改)
 */
@Component
public class SlotMerger {

    public void merge(DialogState state,
                      DialogActEnum act,
                      Map<String, String> newSlots) {
        if (CollUtil.isEmpty(newSlots)) {
            return;
        }
        Map<String, String> existing = state.getSlotsFilled();

        if (act == DialogActEnum.REFINE) {
            // 修正:覆盖
            existing.putAll(newSlots);
        } else if (act == DialogActEnum.ANSWER_SLOT) {
            // 补全:只填缺失
            for (Map.Entry<String, String> e : newSlots.entrySet()) {
                if (CollUtil.isEmpty(state.getSlotsMissing())
                        || state.getSlotsMissing().contains(e.getKey())) {
                    existing.put(e.getKey(), e.getValue());
                }
            }
        }

        // 重新计算缺失槽位
        if (CollUtil.isNotEmpty(state.getSlotsMissing())) {
            state.getSlotsMissing().removeIf(existing::containsKey);
        }
    }
}
```

### 13.4 L4ClarificationHandler — 主流程

```java
package com.example.agent.service;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.example.agent.config.IntentCatalogLoader;
import com.example.agent.domain.entity.DialogState;
import com.example.agent.domain.entity.Intent;
import com.example.agent.domain.entity.SlotDefinition;
import com.example.agent.domain.enums.DialogActEnum;
import com.example.agent.domain.enums.DialogStateEnum;
import com.example.agent.domain.enums.LayerEnum;
import com.example.agent.domain.enums.TopicDecisionEnum;
import com.example.agent.domain.dto.IntentMatchVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * L4:Few-Slot 澄清主流程。
 * 接收 L3 低置信结果,触发澄清;接收用户后续回应,做话题判定。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L4ClarificationHandler {

    private final DialogStateStore stateStore;
    private final DialogActClassifier dialogActClassifier;
    private final SlotMerger slotMerger;
    private final IntentCatalogLoader catalogLoader;

    @Value("${agent.intent.l4.max-rounds}")
    private Integer maxRounds;

    @Value("${agent.intent.l4.max-session-rounds}")
    private Integer maxSessionRounds;

    /**
     * 首次进入澄清:把候选意图/已填槽位写入 state,生成第一句反问。
     */
    public IntentMatchVO enterClarify(String sessionId,
                                      String candidateIntent,
                                      Double confidence,
                                      java.util.Map<String, String> slotsAlreadyFilled) {
        DialogState state = stateStore.getOrCreate(sessionId);
        state.setCurrentState(DialogStateEnum.AWAITING_CLARIFY);
        state.setCandidateIntent(candidateIntent);
        state.setCandidateConfidence(confidence);
        state.getSlotsFilled().putAll(slotsAlreadyFilled);
        state.setSlotsMissing(computeMissingSlots(candidateIntent, slotsAlreadyFilled));

        return buildAskReply(state);
    }

    /**
     * 用户回应进入澄清:判定话题转移 vs 延续。
     */
    public IntentMatchVO handleUserResponse(String sessionId, String userText) {
        DialogState state = stateStore.getOrCreate(sessionId);

        // 全局护栏
        if (state.getClarifyRound() >= maxRounds) {
            return forceOod(state, "max_clarify_rounds_exceeded");
        }
        if (state.getUnclearStreak() >= 2) {
            return forceOod(state, "unclear_streak_exceeded");
        }

        DialogActClassifier.Decision decision = dialogActClassifier.decide(
                state, userText, /* currentEmb */ null);

        state.getRecentUserTurns().add(userText);

        if (decision.getDecision() == TopicDecisionEnum.SHIFT) {
            // 话题转移:不在此层处理,标记回 INIT 让外层重跑全链路
            state.setCurrentState(DialogStateEnum.INIT);
            state.setCandidateIntent(null);
            state.setCandidateConfidence(null);
            state.getSlotsFilled().clear();
            state.getSlotsMissing().clear();
            state.setClarifyRound(0);
            state.resetUnclearStreak();
            stateStore.save(state);

            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setNeedUserResponse(false);
            vo.setReply("TOPIC_SHIFT:" + userText); // 哨兵值,外层识别后走 L1 重跑
            return vo;
        }

        if (decision.getDecision() == TopicDecisionEnum.UNCLEAR) {
            state.incrementUnclearStreak();
            state.incrementClarifyRound();
            stateStore.save(state);

            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setNeedUserResponse(true);
            vo.setReply(StrUtil.format(
                    "抱歉没理解您的意思。您是想继续问【{}】,还是有其他问题?",
                    intentNameSafely(state.getCandidateIntent())));
            return vo;
        }

        // CONTINUATION:合并槽位
        state.incrementClarifyRound();
        state.resetUnclearStreak();
        DialogActEnum act = inferActFromSignals(decision);
        slotMerger.merge(state, act, /* extractedSlots */ java.util.Map.of());

        // 槽位齐 → CONFIRMED
        if (CollUtil.isEmpty(state.getSlotsMissing())) {
            state.setCurrentState(DialogStateEnum.CONFIRMED);
            stateStore.save(state);
            IntentMatchVO vo = new IntentMatchVO();
            vo.setFinalLayer(LayerEnum.L4_CLARIFY);
            vo.setIntentId(state.getCandidateIntent());
            vo.setConfidence(state.getCandidateConfidence());
            vo.setSlots(state.getSlotsFilled());
            vo.setNeedUserResponse(false);
            vo.setReply("OK,正在为您处理。");
            return vo;
        }

        // 仍缺槽位,继续问
        stateStore.save(state);
        return buildAskReply(state);
    }

    private IntentMatchVO buildAskReply(DialogState state) {
        String missingSlot = state.getSlotsMissing().get(0);
        Intent intent = catalogLoader.getIntent(state.getCandidateIntent());
        String question = "请问需要补充什么信息?";
        if (ObjectUtil.isNotNull(intent) && CollUtil.isNotEmpty(intent.getRequiredSlots())) {
            for (SlotDefinition sd : intent.getRequiredSlots()) {
                if (sd.getName().equals(missingSlot)) {
                    question = sd.getClarifyingQuestion();
                    break;
                }
            }
        }
        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(LayerEnum.L4_CLARIFY);
        vo.setIntentId(state.getCandidateIntent());
        vo.setConfidence(state.getCandidateConfidence());
        vo.setReply(question);
        vo.setNeedUserResponse(true);
        return vo;
    }

    private List<String> computeMissingSlots(String intentId,
                                             java.util.Map<String, String> filled) {
        Intent intent = catalogLoader.getIntent(intentId);
        if (ObjectUtil.isNull(intent) || CollUtil.isEmpty(intent.getRequiredSlots())) {
            return List.of();
        }
        return intent.getRequiredSlots().stream()
                .map(SlotDefinition::getName)
                .filter(name -> !filled.containsKey(name))
                .toList();
    }

    private DialogActEnum inferActFromSignals(DialogActClassifier.Decision d) {
        // 简化:lexical 信号决定是 REFINE 还是 ANSWER_SLOT
        // 生产实现:用 L3 LLM 输出的 slots 与已有槽位对比,有冲突则 REFINE
        return DialogActEnum.ANSWER_SLOT;
    }

    private String intentNameSafely(String intentId) {
        Intent i = catalogLoader.getIntent(intentId);
        return ObjectUtil.isNotNull(i) ? i.getName() : intentId;
    }

    private IntentMatchVO forceOod(DialogState state, String reason) {
        state.setCurrentState(DialogStateEnum.ABANDONED);
        stateStore.save(state);
        log.warn("Force OOD, sessionId={}, reason={}", state.getSessionId(), reason);

        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(LayerEnum.OOD);
        vo.setReply("抱歉,我没能理解您的需求,已为您转交人工。");
        vo.setNeedUserResponse(false);
        return vo;
    }
}
```

---

## 十四、OOD 拒答处理器

```java
package com.example.agent.service;

import com.example.agent.config.IntentCatalogLoader;
import com.example.agent.domain.dto.OodVO;
import com.example.agent.domain.entity.Intent;
import cn.hutool.core.collection.CollUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class OodHandler {

    private final IntentCatalogLoader catalogLoader;

    public OodVO handle(String reason) {
        List<Intent> all = catalogLoader.getIntentList();
        String supported = CollUtil.isEmpty(all) ? "暂无"
                : all.stream().map(Intent::getName).collect(Collectors.joining("、"));

        String reply = String.format(
                "抱歉,您的问题超出我当前的支持范围。我目前可以帮您:%s。请尝试描述上述范围内的需求。",
                supported);

        return OodVO.of(reply, reason);
    }
}
```

---

## 十五、编排服务(IntentRecognitionService)

```java
package com.example.agent.service;

import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.example.agent.domain.dto.IntentMatchVO;
import com.example.agent.domain.dto.IntentRecognizeBO;
import com.example.agent.domain.entity.DialogState;
import com.example.agent.domain.enums.DialogStateEnum;
import com.example.agent.domain.enums.LayerEnum;
import com.example.agent.service.L1RuleMatcher.MatchResult;
import com.example.agent.service.L2VectorRetriever.RetrievalResult;
import com.example.agent.service.L2VectorRetriever.Verdict;
import com.example.agent.service.L3LlmClassifier.ClassifyResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 意图识别编排主流程。
 * L1 → L2 → L3 → L4 → OOD。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntentRecognitionService {

    private final L1RuleMatcher l1;
    private final L2VectorRetriever l2;
    private final L3LlmClassifier l3;
    private final L4ClarificationHandler l4;
    private final OodHandler ood;
    private final DialogStateStore stateStore;

    public IntentMatchVO recognize(IntentRecognizeBO bo) {
        String sessionId = bo.getSessionId();
        String query = bo.getQuery();

        // ===== 多轮:若 state 处于 AWAITING_CLARIFY,先走 L4 处理用户回应 =====
        DialogState state = stateStore.getOrCreate(sessionId);
        if (state.getCurrentState() == DialogStateEnum.AWAITING_CLARIFY) {
            IntentMatchVO r = l4.handleUserResponse(sessionId, query);
            // 话题转移哨兵:重跑全链路
            if (ObjectUtil.isNotNull(r.getReply()) && r.getReply().startsWith("TOPIC_SHIFT:")) {
                String newQuery = r.getReply().substring("TOPIC_SHIFT:".length());
                log.info("Topic shift detected, re-run pipeline, sessionId={}", sessionId);
                return runCascade(sessionId, newQuery);
            }
            return r;
        }

        return runCascade(sessionId, query);
    }

    private IntentMatchVO runCascade(String sessionId, String query) {
        // ===== L1:规则匹配 =====
        MatchResult l1r = l1.match(query);
        if (l1r.hit()) {
            return finalizeVO(l1r.getFinalLayer(), l1r.getIntentId(),
                    l1r.getConfidence(), l1r.getSlots(),
                    "OK,正在为您处理。", false);
        }

        // ===== L2:向量检索 =====
        RetrievalResult l2r = l2.retrieve(query);
        if (l2r.getVerdict() == Verdict.HIGH) {
            return finalizeVO(l2r.getFinalLayer(), l2r.getIntentId(),
                    l2r.getSimilarity(), java.util.Map.of(),
                    "OK,正在为您处理。", false);
        }
        if (l2r.getVerdict() == Verdict.LOW) {
            // 强 OOD 倾向,但保留 L3 兜底(可选)
            var oodVo = ood.handle("l2_low_similarity");
            return finalizeVO(LayerEnum.OOD, null, 0.0, java.util.Map.of(),
                    oodVo.getReply(), false);
        }

        // ===== L3:LLM 分类(MIDDLE 区) =====
        ClassifyResult l3r = l3.classify(query, java.util.List.of(l2r.getIntentId()));
        if (!Boolean.TRUE.equals(l3r.getIsInDomain())) {
            var oodVo = ood.handle("l3_out_of_domain");
            return finalizeVO(LayerEnum.OOD, null, l3r.getConfidence(),
                    java.util.Map.of(), oodVo.getReply(), false);
        }
        if (l3.isConfident(l3r)) {
            return finalizeVO(l3r.getFinalLayer(), l3r.getIntentId(),
                    l3r.getConfidence(), l3r.getSlots(),
                    "OK,正在为您处理。", false);
        }

        // ===== L4:Few-Slot 澄清 =====
        return l4.enterClarify(sessionId, l3r.getIntentId(),
                l3r.getConfidence(), l3r.getSlots());
    }

    private IntentMatchVO finalizeVO(LayerEnum layer,
                                     String intentId,
                                     Double confidence,
                                     java.util.Map<String, String> slots,
                                     String reply,
                                     Boolean needUserResponse) {
        IntentMatchVO vo = new IntentMatchVO();
        vo.setFinalLayer(layer);
        vo.setIntentId(intentId);
        vo.setConfidence(confidence);
        vo.setSlots(slots);
        vo.setReply(reply);
        vo.setNeedUserResponse(needUserResponse);
        log.info("Finalize, layer={}, intent={}, confidence={}", layer, intentId, confidence);
        return vo;
    }
}
```

---

## 十六、Controller

```java
package com.example.agent.controller;

import com.example.agent.domain.dto.IntentMatchVO;
import com.example.agent.domain.dto.IntentRecognizeBO;
import com.example.agent.service.IntentRecognitionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final IntentRecognitionService service;

    @PostMapping("/recognize")
    public IntentMatchVO recognize(@Valid @RequestBody IntentRecognizeBO bo) {
        return service.recognize(bo);
    }
}
```

**调用示例**:

```bash
# 单轮命中
curl -X POST http://localhost:8080/api/agent/recognize \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"今天北京天气"}'

# 返回(可能命中 L1)
# {"finalLayer":"L1_RULE","intentId":"intent_weather","confidence":1.0,...}

# 触发澄清
curl -X POST http://localhost:8080/api/agent/recognize \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"我想了解一下天气"}'

# 第二轮:补全槽位
curl -X POST http://localhost:8080/api/agent/recognize \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"上海"}'

# 话题转移
curl -X POST http://localhost:8080/api/agent/recognize \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"算了,帮我订机票"}'
```

---

## 十七、启动类

```java
package com.example.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AgentIntentApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentIntentApplication.class, args);
    }
}
```

---

## 十八、测试与验证

### 18.1 单元测试示例(L4 话题判定)

```java
package com.example.agent.service;

import com.example.agent.domain.entity.DialogState;
import com.example.agent.domain.enums.TopicDecisionEnum;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class DialogActClassifierTest {

    @Autowired
    private DialogActClassifier classifier;

    @Test
    void testTopicShift_byLexicalMarker() {
        DialogState state = new DialogState();
        state.setSessionId("s1");
        state.setCandidateIntent("intent_weather");
        state.getRecentUserTurns().add("查天气");

        DialogActClassifier.Decision d = classifier.decide(state, "算了帮我订机票", null);
        assertEquals(TopicDecisionEnum.SHIFT, d.getDecision());
    }

    @Test
    void testContinuation_byEllipsis() {
        DialogState state = new DialogState();
        state.setSessionId("s2");
        state.setCandidateIntent("intent_weather");
        state.setSlotsMissing(java.util.List.of("city"));
        state.getRecentUserTurns().add("查北京天气");

        DialogActClassifier.Decision d = classifier.decide(state, "那上海呢", null);
        assertEquals(TopicDecisionEnum.CONTINUATION, d.getDecision());
    }
}
```

### 18.2 端到端集成测试

```java
@SpringBootTest
class IntentRecognitionFlowTest {

    @Autowired
    private IntentRecognitionService service;

    @Test
    void testMultiTurn_clarifyAndTopicShift() {
        // T1:模糊输入,触发澄清
        var r1 = service.recognize(bo("session-1", "查天气"));
        // 期望 finalLayer = L4_CLARIFY, needUserResponse = true

        // T2:补全槽位
        var r2 = service.recognize(bo("session-1", "上海"));
        // 期望 CONFIRMED 或继续澄清

        // T3:话题转移
        var r3 = service.recognize(bo("session-1", "算了,查航班"));
        // 期望重新走全链路,识别为 intent_flight
    }

    private IntentRecognizeBO bo(String sid, String q) {
        IntentRecognizeBO b = new IntentRecognizeBO();
        b.setSessionId(sid);
        b.setQuery(q);
        return b;
    }
}
```

### 18.3 验证 checklist

| 场景 | 预期层 | 预期结果 |
|------|--------|---------|
| `"今天北京天气"` | L1 | 命中 intent_weather |
| `"周末气温如何"` | L2 | sim ≥ simHigh,直接路由 |
| `"我想了解一下天气状况"` | L3 | confidence ≥ 阈值 → 路由 |
| `"那上海呢"` | L4 | CONTINUATION,city 槽位改写 |
| `"算了订机票"` | L4 → 重跑 | TOPIC_SHIFT → intent_flight |
| `"asdfghjkl"` | OOD | 返回拒答 + 引导 |

---

## 附录:工程化补充建议

1. **可观测性**:在 `IntentRecognitionServiceImpl` 落完整埋点(query、各层 latency、final decision)→ 接入 Prometheus + Grafana
2. **结果缓存**:对 L1 高频 query 命中走 Caffeine 缓存
3. **阈值热更新**:把 `application.yml` 阈值迁到 Nacos / Apollo,业务可调
4. **状态存储**:`DialogStateStore` 切 Redis(设置 TTL,例如 30 分钟),支持多实例
5. **Embedding 预计算**:`VectorStoreConfig.seedVectorStore()` 启动时执行,避免冷启动慢;新增意图时调用 `/internal/reseed` 接口重灌
6. **LLM 调用降级**:L3/L4 的 LLM 调用走熔断器(Resilience4j),失败时降级到 L2 verdict
7. **异步化**:L3 LLM 调用可改异步(`CompletableFuture`),与 L1/L2 并行启动,但 L3 依赖 L2 结果,实际收益有限
8. **配置校验**:`@ConfigurationProperties` + `@Validated` 替代 `@Value`,启动期校验阈值合法性

---

**最大风险**:`intent-catalog.yaml` 的设计质量直接决定整体效果。建议先与业务对齐意图目录,再投入工程实现。

