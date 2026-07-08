package com.hmoob.supportcopilot.graph;

import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;
import com.hmoob.supportcopilot.graph.config.ChatRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端验证:查询重写 + 并行检索链路能完整跑通。
 *
 * <p>不验证 LLM / 检索的真实结果(依赖外部 api-key),只验证:
 * <ul>
 *   <li>ChatRunner.run 不抛异常</li>
 *   <li>最终 IntentMatchVO 非空且有 finalLayer</li>
 * </ul>
 * </p>
 */
@SpringBootTest
class QueryRewriteParallelFlowTest {

    @Autowired
    private ChatRunner chatRunner;

    @Test
    void run_normalQuery_completesFullPipelineWithoutException() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("qrw1");
        bo.setQuery("E102 错误码怎么处理");

        IntentMatchVO vo = chatRunner.run(bo);

        assertNotNull(vo, "IntentMatchVO must not be null");
        assertNotNull(vo.getFinalLayer(), "finalLayer must be set");
    }

    @Test
    void run_unknownQuery_completesAsOodWithoutException() {
        IntentRecognizeBO bo = new IntentRecognizeBO();
        bo.setSessionId("qrw2");
        bo.setQuery("asdfghjkl");

        IntentMatchVO vo = chatRunner.run(bo);

        assertNotNull(vo);
        assertTrue(vo.getFinalLayer() != null);
    }
}
