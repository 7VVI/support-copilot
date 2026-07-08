package com.hmoob.supportcopilot.intent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 意图识别分层开关。绑定 {@code agent.intent.layer.{l1,l2,l3}.enabled}。
 *
 * <p>用途:优雅降级(缺 LLM/向量库)与环境差异化部署。L4(澄清)始终启用,
 * 不在此开关范围内 —— 关掉 L4 会破坏 AWAITING_CLARIFY 状态分支。</p>
 *
 * <p>校验:L1/L2/L3 至少开启一层,否则启动失败(由 IntentRecognitionServiceImpl
 * 构造器兜底校验,避免本模块引入 jakarta.validation 依赖)。</p>
 */
@Data
@ConfigurationProperties(prefix = "agent.intent.layer")
public class IntentLayerProperties {

    private LayerConfig l1 = new LayerConfig();
    private LayerConfig l2 = new LayerConfig();
    private LayerConfig l3 = new LayerConfig();

    public boolean isL1Enabled() {
        return l1.enabled;
    }

    public boolean isL2Enabled() {
        return l2.enabled;
    }

    public boolean isL3Enabled() {
        return l3.enabled;
    }

    public boolean isAtLeastOneLayerEnabled() {
        return l1.enabled || l2.enabled || l3.enabled;
    }

    @Data
    public static class LayerConfig {
        private boolean enabled = true;
    }
}
