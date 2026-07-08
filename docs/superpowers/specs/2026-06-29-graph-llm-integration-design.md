# Graph 模块正式接入 LLM 设计 (M5)

> 日期: 2026-06-29
> 状态: 设计已确认,待写实施计划
> 范围: 把 graph 模块当前 stub 的 draft 生成与 reflection 评审换成真实 LLM 调用

## 1. 背景与目标

当前 graph 级联里两个节点是 stub:

- **`GenerateDraftNode`** — 把 RAG chunks 字符串拼接,源码明确写着 "M4 stub 回答,真实 LLM 待 M5 接入"
- **`ReflectionStrategy`** — 接口已抽好,`StubReflectionStrategy` 固定返回 8.0 通过

`ChatClient` 在上一轮 `ChatClientConfiguration` 已能注入(dev/prod 有 key 时)。本设计把这两个 stub 正式接上 LLM,做**业务域感知**的处理(售后/技术/产品)。

**非目标:**

- 不动 L1/L2/L3/L4 级联结构
- 不动 graph 路由(`routeByIntent` / `routeAfterRag` / `routeByScore`)
- 不改 `LayerEnum`、`IntentMatchVO` 结构
- 不改 SSE 事件协议

## 2. 架构

### 2.1 多 ChatClient 装配

扩展 `ChatClientConfiguration`,从 1 个 ChatClient 变成 **5 个**,共用同一个 `ChatModel`(由 `DashScopeChatAutoConfiguration` 自动装配的 `DashScopeChatModel`):

| Bean 名 | defaultSystem | 用途 | 注入方 |
|---|---|---|---|
| `chatClient` (`@Primary`) | 无 | L3 意图分类、OOD 细分(inline prompt) | `L3LlmClassifier`、`OodHandler` 的 `ObjectProvider<ChatClient>` |
| `chatClientAftersales` | 售后客服角色 | draft-售后域 | `LlmDraftStrategy` |
| `chatClientTech` | 技术顾问角色 | draft-技术域 | `LlmDraftStrategy` |
| `chatClientProduct` | 产品顾问角色 | draft-产品域 | `LlmDraftStrategy` |
| `chatClientReflection` | 评审员角色 | reflection 评审 | `LlmReflectionStrategy` |

**装配约束:**

- 5 个 Bean 全部用 `ObjectProvider<ChatModel>` 兜底;没 api-key 时 5 个都不创建,下游全部走 stub 路径,不阻塞启动
- 4 个 domain/reflection Bean 用 `@Qualifier` 区分,避免类型注入歧义
- `@Primary` 加在通用 `chatClient` 上,现有 `ObjectProvider<ChatClient>`(L3/OOD)无感拿到默认那个

### 2.2 DraftStrategy 接口(新,graph.draft 包)

镜像 `ReflectionStrategy` 模式:

```java
public interface DraftStrategy {
    String generate(DraftInput input);
    String strategyName();
}
```

```java
@Data
public class DraftInput {
    private String userQuery;
    private List<DocChunk> ragContext;
    private BusinessDomainEnum domain;     // 选哪个 ChatClient
    private String previousDraft;          // 重试时非空
    private String reflectionFeedback;     // 重试时非空
}
```

两个实现:

- **`LlmDraftStrategy`** — `@ConditionalOnProperty(prefix="agent.draft", name="strategy", havingValue="llm", matchIfMissing=true)`(默认)
- **`StubDraftStrategy`** — `havingValue="stub"`(显式 opt-in,测试/省钱)

### 2.3 LlmDraftStrategy 内部流程

```
generate(input):
  1. selectClient(domain) → ObjectProvider<ChatClient> getIfAvailable()
     AFTERSALES → chatClientAftersales
     TECH       → chatClientTech
     PRODUCT    → chatClientProduct
     null       → AFTERSALES(兜底)
  2. client == null → stubFallback(input)   # 拼 RAG chunks,搬现有 GenerateDraftNode 逻辑
  3. client 有 → buildUserPrompt(input) → client.prompt().user(prompt).call()...getText()
  4. LLM 异常 → stubFallback(input)
```

### 2.4 LlmReflectionStrategy(新,reflection 模块)

- `@ConditionalOnProperty(prefix="agent.reflection", name="strategy", havingValue="llm", matchIfMissing=true)`(默认)
- 注入 `@Qualifier("chatClientReflection") ObjectProvider<ChatClient>`,null 时走 stub 兜底(固定 8.0 通过)
- `StubReflectionStrategy` 翻转:`matchIfMissing=true` 去掉,改成纯 `havingValue="stub"`(显式 opt-in)

### 2.5 GenerateDraftNode 改造

从"自己拼字符串"瘦身成:

1. 从 state 读 query/ragContext/feedback/previousDraft + intentResult.domain,组装 `DraftInput`
2. 调 `draftStrategy.generate(input)`
3. 结果写回 `DRAFT_ANSWER`,`RETRY_COUNT` 自增,SSE emit `draft` 事件(不变)

`GraphConfiguration` 注入 `DraftStrategy`,传给 `GenerateDraftNode` 构造器。

## 3. Prompt 设计

### 3.1 system prompt(固化进 ChatClient bean)

**chatClientAftersales:**
> 你是 support-copilot 售后客服助手。专注故障排查、使用咨询、退货咨询。基于知识库作答,步骤清晰、语气耐心。资料不足坦诚说明并建议联系人工客服,不编造。中文回复。

**chatClientTech:**
> 你是 support-copilot 技术顾问。专注架构咨询、技术文档、API 集成。基于文档作答,术语准确,必要时给代码示例。资料不足坦诚说明,不编造。中文回复。

**chatClientProduct:**
> 你是 support-copilot 产品顾问。专注规格、价格、产品对比。基于资料作答,数据准确,不猜测价格(无资料建议咨询销售)。资料不足坦诚说明。中文回复。

**chatClientReflection:**
> 你是客服回答质量评审员。从准确性、完整性、相关性、语气 4 维度评估。客观严格,不被文笔误导。输出严格 JSON。

**chatClient(@Primary):** 无 defaultSystem(L3/OOD 用 inline prompt,避免干扰)。

### 3.2 draft user prompt 模板

**首次:**
```
用户问题:{userQuery}

知识库参考:
[1] {title1}:{content1}
[2] {title2}:{content2}
...

请基于上述资料回答。直接给答案,不要重复问题,不要"根据知识库"之类的前言。
资料不足时坦诚说明并建议联系人工客服。
```

**重试(previousDraft / reflectionFeedback 非空):**
```
用户问题:{userQuery}

知识库参考:
[1] {title1}:{content1}
...

上一版草稿:
{previousDraft}

评审反馈:
{reflectionFeedback}

请根据反馈改进回答。
```

**空 RAG context:** 不短路,照样调 LLM(system prompt 已指示坦诚说明),让 LLM 自然表达"未找到资料"。

### 3.3 reflection user prompt + JSON 输出

```
用户问题:{userQuery}

知识库参考:
[1] {title1}:{content1}
...

待评审草稿:
{draftAnswer}

请评审。输出严格 JSON:
{"totalScore": 0.0~10.0, "needsRewrite": true|false, "feedback": "..."}
只输出 JSON。needsRewrite=true 时 feedback 必须给明确改稿方向。
```

Jackson 解析 `{totalScore, needsRewrite, feedback}`,失败或 LLM 异常 → 返回 8.0 / needsRewrite=false 兜底。

## 4. 配置

`application.yml` 加/改:

```yaml
agent:
  draft:
    strategy: llm        # llm (default) | stub
  reflection:
    strategy: llm        # llm (default) | stub  (新增,原默认 stub)
    enabled: true
    pass-score: 7.0      # 暂未使用(routing 看 needsRewrite),保留
    max-retry: 2
    enabled-domains: [PRODUCT, TECH]
```

`matchIfMissing=true` 让 `strategy` 不配也默认 llm。显式写 `llm` 是文档性配置。

## 5. 异常与降级

| 场景 | 行为 |
|---|---|
| dev/test 无 api-key,5 个 ChatClient bean 都不存在 | `LlmDraftStrategy` / `LlmReflectionStrategy` 内部 `client==null` → stub 兜底(拼 RAG chunks / 8.0 通过) |
| LLM 调用抛异常(网络/超时/限流) | 策略内部 try-catch → stub 兜底 |
| LLM 返回非 JSON / JSON 解析失败 | reflection 走 stub 兜底;draft 走 stub 兜底 |
| `agent.reflection.strategy=stub` 显式 opt-in | `StubReflectionStrategy` 生效,LlmReflectionStrategy 不装配 |
| `agent.draft.strategy=stub` 显式 opt-in | `StubDraftStrategy` 生效 |

`ReflectNode` 本身已有 try-catch 兜底(8.0 通过),双层保险。

## 6. 测试策略

| 测试 | 验证点 |
|---|---|
| `LlmDraftStrategyTest`(新) | mock ChatClient 验证 domain→client 路由 + user prompt 拼装;null ChatClient 走 stub 兜底 |
| `LlmReflectionStrategyTest`(新) | mock ChatClient 验证 JSON 解析(totalScore/needsRewrite/feedback);null ChatClient 走 stub 兜底;异常走 stub 兜底 |
| `StubDraftStrategyTest`(新) | 拼接逻辑和原 GenerateDraftNode stub 输出一致(回归) |
| `StubReflectionStrategyTest`(现有) | 不改,显式构造不受 conditional 影响 |
| `ChatRunnerIntegrationTest`(现有) | 无 api-key 走 stub 兜底,断言 finalLayer 不变,继续过 |

## 7. 影响面清单

**新建(6 个文件):**
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftStrategy.java`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/DraftInput.java`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/LlmDraftStrategy.java`
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/draft/StubDraftStrategy.java`
- `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/LlmReflectionStrategy.java`
- 上述对应的 test 文件

**修改(5 个文件):**
- `support-copilot-web/src/main/java/com/hmoob/supportcopilot/web/config/ChatClientConfiguration.java`(1→5 bean)
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/node/GenerateDraftNode.java`(拼字符串 → 调 strategy)
- `support-copilot-graph/src/main/java/com/hmoob/supportcopilot/graph/config/GraphConfiguration.java`(注入 DraftStrategy)
- `support-copilot-reflection/src/main/java/com/hmoob/supportcopilot/reflection/StubReflectionStrategy.java`(去 matchIfMissing)
- `support-copilot-web/src/main/resources/application.yml`(加 draft / reflection strategy)

## 8. 向后兼容

- `ObjectProvider<ChatModel>` 兜底保证无 key 时所有 LLM 策略都不装配,下游走 stub,启动不报错
- `LlmDraftStrategy.stubFallback()` 输出和现 `GenerateDraftNode` stub 输出**字面一致**,现有 graph 测试断言(看 `finalLayer`,不看 reply 文案)继续过
- `StubReflectionStrategyTest` 不动
- routing 逻辑(`routeByScore` 看 needsRewrite)不变
