package com.hmoob.supportcopilot.common.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 品牌/公司级配置。
 *
 * <p>把"助手名字"、"服务公司"、"客服热线"等业务标识提升为 yml 参数,
 * 便于把 support-copilot 部署到不同公司 —— 改 yml 不改代码。</p>
 *
 * <p>yml 用法:</p>
 * <pre>
 * agent:
 *   brand:
 *     assistant-name: support-copilot
 *     company-name: 中海达
 *     support-hotline: "400-678-6690"
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent.brand")
public class BrandProperties {

    /** 助手名字,会出现在 system prompt 的"你是 X 售后客服助手"位置。默认 support-copilot。 */
    private String assistantName = "support-copilot";

    /** 服务的公司名,空字符串时 prompt 里不会强插公司名。 */
    private String companyName = "";

    /** 客服热线,空字符串时 prompt 里不带号码(只说"联系人工客服")。 */
    private String supportHotline = "";

    /**
     * 能力范围描述(用于 OOD greeting/ood 分支的回复)。
     *
     * <p>应详细列出 domain 内能做什么,部署到不同业务时按实际能力改写。
     * 留空时使用默认值(售后/技术/产品三类的通用能力清单)。</p>
     */
    private String capabilitiesDescription =
            "售后:产品使用咨询、故障排查、退货咨询、说明书查询;\n" +
            "技术:技术文档查询、API 集成、安装指导、参数配置;\n" +
            "产品:产品规格、功能特性、技术参数。";
}
