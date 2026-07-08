# M5 - Reflection 子系统 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development.

**Goal:** 在 M4 的 Graph 上加入 Reflection 节点 + 重试循环。提供 `ReflectionStrategy` 抽象，M5 用 Stub（固定 8.0 分 passthrough）让结构跑通；真实 LLM Self-Refine 待 dashscope starter 兼容后通过 `@ConditionalOnProperty` 切换。

**Architecture：** ReflectNode 接收 draft + context → ReflectionStrategy.evaluate() 返回 ReflectionResult（含 score/feedback/needsRewrite）→ 条件路由：score >= 7.0 或 retry >= maxRetry → finalize；否则 → 回到 generate_draft 带 feedback 重生成。

**Tech Stack：** Spring AI Alibaba Graph 1.0.0.2（M4 已加），无新依赖。

**MVP 范围：**
- ✅ ReflectionStrategy 接口 + StubReflectionStrategy（固定 score=8.0，永不重试）
- ✅ ReflectionResult + ReflectionInput DTO
- ✅ ReflectNode
- ✅ GraphConfiguration 加 reflect 节点 + 条件回边
- ✅ GenerateDraftNode 支持 feedback 输入（重写模式）
- ✅ StateKeys 加 REFLECTION_SCORE/FEEDBACK/RETRY_COUNT
- ⏸ 真实 Self-Refine LLM 调用（待 dashscope starter）
- ⏸ 5 维度评分（accuracy/completeness/relevance/safety/citation）

**Verification Gate：**
1. `mvn clean install` BUILD SUCCESS
2. `mvn test` 全部通过（M4 78 + M5 新增约 5-8）
3. GraphExecution 仍正常（T01/T07 不退化）
4. 新测试：ReflectionStubEvaluateTest + ReflectNode passthrough 验证

---

## File Structure

```
support-copilot-domain/src/main/java/com/example/supportcopilot/domain/dto/
└── ReflectionResult.java                  # 评分结果 DTO

support-copilot-reflection/src/main/java/com/example/supportcopilot/reflection/
├── ReflectionStrategy.java                # 接口
├── ReflectionInput.java                   # 输入 DTO
├── StubReflectionStrategy.java            # 固定 8.0 passthrough
└── config/ReflectionAutoConfiguration.java # M1 已有

support-copilot-graph/src/main/java/com/example/supportcopilot/graph/
├── state/StateKeys.java                   # 加 REFLECTION_*
├── node/ReflectNode.java                  # 新节点
└── node/GenerateDraftNode.java            # 改：支持 feedback 输入
```

---

## Task 1: ReflectionInput + ReflectionResult + ReflectionStrategy

**Files:**
- Create: `support-copilot-domain/src/main/java/com/example/supportcopilot/domain/dto/ReflectionResult.java`
- Create: `support-copilot-reflection/src/main/java/com/example/supportcopilot/reflection/ReflectionInput.java`
- Create: `support-copilot-reflection/src/main/java/com/example/supportcopilot/reflection/ReflectionStrategy.java`

- [ ] **Step 1: ReflectionResult**

```java
package com.example.supportcopilot.domain.dto;

import lombok.Data;

@Data
public class ReflectionResult {
    /** 0-10 总分 */
    private Double totalScore;
    /** 是否需要重写 */
    private Boolean needsRewrite;
    /** 评审反馈(给重写 prompt 用) */
    private String feedback;
}
```

- [ ] **Step 2: ReflectionInput**

```java
package com.example.supportcopilot.reflection;

import com.example.supportcopilot.domain.entity.DocChunk;
import lombok.Data;

import java.util.List;

@Data
public class ReflectionInput {
    private String userQuery;
    private List<DocChunk> ragContext;
    private String draftAnswer;
}
```

- [ ] **Step 3: ReflectionStrategy 接口**

```java
package com.example.supportcopilot.reflection;

public interface ReflectionStrategy {

    ReflectionResult evaluate(ReflectionInput input);

    String strategyName();
}
```

- [ ] **Step 4: 编译 + 提交**

```bash
mvn -pl support-copilot-domain,support-copilot-reflection -am compile
git add support-copilot-domain/ support-copilot-reflection/
git commit -m "feat(reflection): add ReflectionStrategy interface and DTOs"
```

---

## Task 2: StubReflectionStrategy（TDD）

**Files:**
- Create: `support-copilot-reflection/src/main/java/com/example/supportcopilot/reflection/StubReflectionStrategy.java`
- Test: `support-copilot-reflection/src/test/java/com/example/supportcopilot/reflection/StubReflectionStrategyTest.java`

- [ ] **Step 1: 测试**

```java
package com.example.supportcopilot.reflection;

import com.example.supportcopilot.domain.dto.ReflectionResult;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class StubReflectionStrategyTest {

    private final StubReflectionStrategy strategy = new StubReflectionStrategy();

    @Test
    void strategyName_isStub() {
        assertEquals("stub", strategy.strategyName());
    }

    @Test
    void evaluate_returnsFixedPassingScore() {
        ReflectionInput input = new ReflectionInput();
        input.setUserQuery("test");
        input.setDraftAnswer("draft answer");

        ReflectionResult result = strategy.evaluate(input);

        assertNotNull(result);
        assertEquals(8.0, result.getTotalScore());
        assertFalse(result.getNeedsRewrite());
    }
}
```

- [ ] **Step 2: StubReflectionStrategy**

```java
package com.example.supportcopilot.reflection;

import com.example.supportcopilot.domain.dto.ReflectionResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.reflection", name = "strategy", havingValue = "stub", matchIfMissing = true)
public class StubReflectionStrategy implements ReflectionStrategy {

    /** M5 stub: 固定 8.0 分,passthrough,不触发重写 */
    private static final double STUB_SCORE = 8.0;

    @Override
    public ReflectionResult evaluate(ReflectionInput input) {
        log.info("StubReflectionStrategy evaluated (passthrough), query={}, score={}",
                input.getUserQuery(), STUB_SCORE);

        ReflectionResult result = new ReflectionResult();
        result.setTotalScore(STUB_SCORE);
        result.setNeedsRewrite(false);
        result.setFeedback("Stub 评审:固定通过");
        return result;
    }

    @Override
    public String strategyName() {
        return "stub";
    }
}
```

- [ ] **Step 3: 编译 + 提交**

```bash
mvn -pl support-copilot-reflection -am test -Dtest=StubReflectionStrategyTest
git add support-copilot-reflection/
git commit -m "feat(reflection): add StubReflectionStrategy with fixed 8.0 passthrough"
```

---

## Task 3: StateKeys 加 REFLECTION_* + 改 GenerateDraftNode

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/example/supportcopilot/graph/state/StateKeys.java`
- Modify: `support-copilot-graph/src/main/java/com/example/supportcopilot/graph/node/GenerateDraftNode.java`

- [ ] **Step 1: StateKeys 加 3 个 key**

在 StateKeys 类中加入：

```java
public static final String REFLECTION_SCORE = "reflectionScore";
public static final String REFLECTION_FEEDBACK = "reflectionFeedback";
public static final String REFLECTION_NEEDS_REWRITE = "reflectionNeedsRewrite";
```

- [ ] **Step 2: 改 GenerateDraftNode 支持 feedback**

修改 GenerateDraftNode，当 state 中有 REFLECTION_FEEDBACK 时，附加到 draft（表示重写）：

```java
package com.example.supportcopilot.graph.node;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.example.supportcopilot.domain.entity.DocChunk;
import com.example.supportcopilot.graph.state.ChatStateAccessor;
import com.example.supportcopilot.graph.state.StateKeys;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
public class GenerateDraftNode implements NodeAction {

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);
        List<DocChunk> chunks = acc.getRagContext();
        String query = acc.getUserQuery();
        String feedback = state.value(StateKeys.REFLECTION_FEEDBACK, "");

        StringBuilder draft = new StringBuilder();
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("[根据评审反馈改进] ");
        }
        if (CollUtil.isEmpty(chunks)) {
            draft.append("关于「").append(query).append("」,我目前没有找到相关资料。");
            draft.append("(M4 stub 回答,真实 LLM 待 M5 接入)");
        } else {
            draft.append("根据知识库,关于「").append(query).append("」:\n\n");
            String references = chunks.stream()
                    .limit(3)
                    .map(c -> {
                        String title = c.getMetadata() != null ? c.getMetadata().getTitleH1() : "";
                        return "- [" + (title == null ? "" : title) + "] " + c.getContent();
                    })
                    .collect(Collectors.joining("\n"));
            draft.append(references);
        }
        if (StrUtil.isNotBlank(feedback)) {
            draft.append("\n\n[已根据反馈调整:").append(feedback).append("]");
        }

        log.info("GenerateDraftNode (stub) - query={}, feedback_present={}, draft_len={}",
                query, StrUtil.isNotBlank(feedback), draft.length());
        return Map.of("draftAnswer", draft.toString());
    }
}
```

- [ ] **Step 3: 编译 + 提交**

```bash
mvn -pl support-copilot-graph -am compile
git add support-copilot-graph/
git commit -m "feat(graph): add reflection state keys and feedback-aware GenerateDraftNode"
```

---

## Task 4: ReflectNode

**Files:**
- Create: `support-copilot-graph/src/main/java/com/example/supportcopilot/graph/node/ReflectNode.java`

- [ ] **Step 1: 实现**

```java
package com.example.supportcopilot.graph.node;

import cn.hutool.core.util.ObjectUtil;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.example.supportcopilot.domain.dto.ReflectionResult;
import com.example.supportcopilot.graph.state.ChatStateAccessor;
import com.example.supportcopilot.graph.state.StateKeys;
import com.example.supportcopilot.reflection.ReflectionInput;
import com.example.supportcopilot.reflection.ReflectionStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@RequiredArgsConstructor
public class ReflectNode implements NodeAction {

    private final ReflectionStrategy strategy;

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);

        ReflectionInput input = new ReflectionInput();
        input.setUserQuery(acc.getUserQuery());
        input.setRagContext(acc.getRagContext());
        input.setDraftAnswer(acc.getDraftAnswer());

        ReflectionResult result;
        try {
            result = strategy.evaluate(input);
        } catch (Exception e) {
            log.error("Reflection failed, defaulting to pass-through", e);
            result = new ReflectionResult();
            result.setTotalScore(8.0);
            result.setNeedsRewrite(false);
            result.setFeedback("(reflection failed, passthrough)");
        }

        log.info("ReflectNode[{}] - score={}, needsRewrite={}",
                strategy.strategyName(), result.getTotalScore(), result.getNeedsRewrite());

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.REFLECTION_SCORE, result.getTotalScore());
        updates.put(StateKeys.REFLECTION_FEEDBACK, result.getFeedback());
        updates.put(StateKeys.REFLECTION_NEEDS_REWRITE, result.getNeedsRewrite());
        return updates;
    }
}
```

- [ ] **Step 2: 编译 + 提交**

```bash
mvn -pl support-copilot-graph -am compile
git add support-copilot-graph/
git commit -m "feat(graph): add ReflectNode wrapping ReflectionStrategy"
```

---

## Task 5: 改 GraphConfiguration 接入 reflect 节点 + 重试循环

**Files:**
- Modify: `support-copilot-graph/src/main/java/com/example/supportcopilot/graph/config/GraphConfiguration.java`

- [ ] **Step 1: 改图结构**

在 GraphConfiguration 中：
1. 注入 `ReflectionStrategy`
2. 创建 `ReflectNode reflect = new ReflectNode(strategy)`
3. `addNode("reflect", AsyncNodeAction.node_async(reflect))`
4. `addEdge("generate_draft", "reflect")` （替换原 `addEdge("generate_draft", "finalize")`）
5. 加 `addConditionalEdges("reflect", routeByScore, Map.of(...))`
6. 路由函数 `routeByScore`：
   - score >= 7.0 或 retry >= maxRetry → "finalize"
   - 否则 → "generate_draft"（重试）

```java
private String routeByScore(OverAllState state) {
    Double score = state.value(StateKeys.REFLECTION_SCORE, 8.0);
    Boolean needsRewrite = state.value(StateKeys.REFLECTION_NEEDS_REWRITE, false);
    Integer retry = state.value(StateKeys.RETRY_COUNT, 0);

    int maxRetry = 2;
    if (!Boolean.TRUE.equals(needsRewrite) || retry >= maxRetry) {
        return "finalize";
    }
    return "generate_draft";
}
```

> 注：retry 计数器需要每次进入 generate_draft 时 +1。M5 简化：让 GenerateDraftNode 自增。或者用一个独立的 IncrementRetryNode。M5 用前者简化。

实际操作：修改 GenerateDraftNode，每次 apply 时读 retry 并 +1 写回。

或者，更简单：routeByScore 直接读 feedback 是否非空作为重试信号。第一次重试时 feedback 为空，第二次有 feedback 但 retry 已经 1。这样不需要复杂计数器，直接用 needsRewrite 标志。

简化方案：
- ReflectNode 设置 REFLECTION_NEEDS_REWRITE
- routeByScore: needsRewrite=false → finalize; 否则 → generate_draft（带 feedback）
- GenerateDraftNode 检查 feedback 是否非空。如果非空且 retryCount >= maxRetry，强制不再加 feedback（避免死循环）。

具体实现交给 implementer 决定，关键是不能死循环。

- [ ] **Step 2: 验证 GraphConfiguration 编译**

```bash
mvn -pl support-copilot-graph -am compile 2>&1 | tail -5
```

- [ ] **Step 3: 运行 M4 已有 E2E 测试,确保没破坏**

```bash
mvn -pl support-copilot-graph -am test -Dtest=ChatRunnerIntegrationTest 2>&1 | tail -10
```

Expected: 2 tests pass (T01, T07)。

- [ ] **Step 4: 提交**

```bash
git add support-copilot-graph/
git commit -m "feat(graph): integrate ReflectNode with retry loop"
```

---

## Task 6: 加 Reflection E2E 测试

**Files:**
- Test: `support-copilot-graph/src/test/java/com/example/supportcopilot/graph/ReflectionFlowTest.java`

- [ ] **Step 1: 测试**

```java
package com.example.supportcopilot.graph;

import com.example.supportcopilot.domain.dto.IntentMatchVO;
import com.example.supportcopilot.domain.dto.IntentRecognizeBO;
import com.example.supportcopilot.domain.enums.LayerEnum;
import com.example.supportcopilot.graph.config.ChatRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
class ReflectionFlowTest {

    @Autowired
    private ChatRunner chatRunner;

    @Test
    void reflect_stubStrategy_passesThrough() {
        // Stub 永远返回 8.0,所以应该直接 finalize,不重试
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("rs1");
        bo.setQuery("API SDK");
        IntentMatchVO vo = chatRunner.run(bo);

        assertNotNull(vo);
        assertEquals(LayerEnum.L1_RULE, vo.getFinalLayer());
        assertEquals("intent_tech_doc", vo.getIntentId());
    }

    @Test
    void reflect_oodPath_doesNotInvoke() {
        // OOD 路径在 IntentRecogize 之后直接 finalize,不进 reflect
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("rs2");
        bo.setQuery("asdfghjkl");
        IntentMatchVO vo = chatRunner.run(bo);

        assertEquals(LayerEnum.OOD, vo.getFinalLayer());
    }
}
```

- [ ] **Step 2: 运行 + 提交**

```bash
mvn -pl support-copilot-graph -am test -Dtest=ReflectionFlowTest 2>&1 | tail -10
git add support-copilot-graph/
git commit -m "test(graph): add ReflectionFlowTest for stub strategy passthrough"
```

---

## Task 7: 最终验证

- [ ] **Step 1: 全量构建+测试**

```bash
cd "D:\Users\Desktop\P-me\support-copilot"
mvn clean install 2>&1 | tail -20
```

Expected: BUILD SUCCESS, 85+ tests pass.

- [ ] **Step 2: Spring Boot 启动 + API 验证**

```bash
mvn -pl support-copilot-web spring-boot:run > /tmp/m5-boot.log 2>&1 &
BOOT_PID=$!
for i in $(seq 1 60); do
  grep -q "Started SupportCopilotApplication" /tmp/m5-boot.log && break
  sleep 1
done
curl -s -X POST http://localhost:8080/api/chat/sync \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"s1","query":"API SDK"}'
kill $BOOT_PID; taskkill //F //IM java.exe 2>/dev/null || true
```

Expected: `finalLayer=L1_RULE, intentId=intent_tech_doc`（Stub reflection 不改变行为）

- [ ] **Step 3: git log**

```bash
git log --oneline | head -10
```

---

## M5 完成检查清单

- [ ] ReflectionStrategy 接口 + StubReflectionStrategy
- [ ] ReflectNode 实现
- [ ] GraphConfiguration 加入 reflect 节点 + 条件回边
- [ ] GenerateDraftNode 支持 feedback 输入
- [ ] M4 已有 E2E 测试不退化
- [ ] 新增 ReflectionFlowTest 通过
- [ ] Spring Boot 可启动,/api/chat/sync 正常

---

## 已知限制（M5 stub 模式）

1. **Stub 不会真评审**：固定返回 8.0，永不触发重试。Graph 中 generate_draft ↔ reflect 的重试循环虽然装配了，但 stub 模式下永远走 finalize
2. **无真实 LLM 调用**：dashscope starter 与 Spring Boot 3.3.4 不兼容，待后续 SB 升级
3. **替换为真实 Self-Refine 时**：实现 `SelfRefineReflectionStrategy implements ReflectionStrategy`，加 `@ConditionalOnProperty(name="agent.reflection.strategy", havingValue="self-refine")`，配置 `agent.reflection.strategy=self-refine` 即可启用
