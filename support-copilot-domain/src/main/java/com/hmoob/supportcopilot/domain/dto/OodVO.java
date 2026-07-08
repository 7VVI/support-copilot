package com.hmoob.supportcopilot.domain.dto;

import lombok.Data;

@Data
public class OodVO {
    private String reply;
    private String reason;
    /** LLM 细分类别:greeting / risk / ood;模板兜底时为 null */
    private String category;

    public static OodVO of(String reply, String reason) {
        OodVO vo = new OodVO();
        vo.setReply(reply);
        vo.setReason(reason);
        return vo;
    }

    public static OodVO of(String reply, String reason, String category) {
        OodVO vo = new OodVO();
        vo.setReply(reply);
        vo.setReason(reason);
        vo.setCategory(category);
        return vo;
    }
}
