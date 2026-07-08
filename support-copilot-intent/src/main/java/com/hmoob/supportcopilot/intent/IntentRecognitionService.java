package com.hmoob.supportcopilot.intent;

import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.dto.IntentRecognizeBO;

/**
 * 意图识别编排服务:依次执行 L1 规则 -> L2 向量 -> L3 LLM -> L4 澄清 / OOD 流转。
 *
 * <p>注意:实现类刻意不标注 {@code @Service}(同 L3LlmClassifier),避免在 M2 阶段
 * 触发 Spring 装配失败。由 Graph(M4)或测试方显式构造。</p>
 */
public interface IntentRecognitionService {

    /**
     * 识别用户输入对应的意图,返回最终判定结果(含 OOD 情况)。
     *
     * @param bo 包含 sessionId 与 query 的请求
     * @return 意图匹配结果,非空
     */
    IntentMatchVO recognize(IntentRecognizeBO bo);
}
