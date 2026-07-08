package com.hmoob.supportcopilot.domain.dto;

import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.domain.enums.LayerEnum;
import lombok.Data;

import java.util.Map;

@Data
public class IntentMatchVO {
    /** 终结在哪一层 */
    private LayerEnum finalLayer;
    /** 业务域 */
    private BusinessDomainEnum domain;
    /** 最终意图,null 表示未识别 */
    private String intentId;
    /** 置信度 */
    private Double confidence;
    /** 槽位 */
    private Map<String, String> slots;
    /** 给用户的回复 */
    private String reply;
    /** 是否需要用户继续回应 */
    private Boolean needUserResponse;
    /** 话题转移标记 */
    private Boolean topicShift = false;
    /** 是否需要联网搜索 */
    private Boolean needsWebSearch = false;
}
