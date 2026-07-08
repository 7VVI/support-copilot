package com.hmoob.supportcopilot.intent.l4;

import cn.hutool.core.collection.CollUtil;
import com.hmoob.supportcopilot.domain.entity.DialogState;
import com.hmoob.supportcopilot.domain.enums.DialogActEnum;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
            existing.putAll(newSlots);
        } else if (act == DialogActEnum.ANSWER_SLOT) {
            List<String> missing = state.getSlotsMissing();
            for (Map.Entry<String, String> e : newSlots.entrySet()) {
                if (CollUtil.isEmpty(missing) || missing.contains(e.getKey())) {
                    existing.put(e.getKey(), e.getValue());
                }
            }
        }

        if (CollUtil.isNotEmpty(state.getSlotsMissing())) {
            List<String> remaining = state.getSlotsMissing().stream()
                    .filter(s -> !existing.containsKey(s))
                    .collect(Collectors.toList());
            state.setSlotsMissing(remaining);
        }
    }
}
