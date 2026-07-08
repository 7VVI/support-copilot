package com.hmoob.supportcopilot.web.controller;

import cn.hutool.core.collection.CollUtil;
import com.hmoob.supportcopilot.common.api.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.Message;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 会话历史查询接口 —— 调试用。
 *
 * <p>读取 {@link ChatMemoryRepository} 里存的 message 列表,
 * 转成简洁的 {role, content} DTO 返回。</p>
 */
@RestController
@RequestMapping("/api/session")
@RequiredArgsConstructor
public class SessionController {

    private final ChatMemoryRepository chatMemoryRepository;

    @GetMapping("/{sessionId}/history")
    public Result<List<HistoryEntry>> history(
            @PathVariable String sessionId,
            @RequestParam(defaultValue = "20") int lastN) {
        List<Message> messages = chatMemoryRepository.findByConversationId(sessionId);
        if (CollUtil.isEmpty(messages)) {
            return Result.success(List.of());
        }
        int from = Math.max(0, messages.size() - lastN);
        List<HistoryEntry> entries = new ArrayList<>(messages.size() - from);
        for (Message m : messages.subList(from, messages.size())) {
            entries.add(new HistoryEntry(
                    m.getMessageType().name().toLowerCase(),
                    m.getText() == null ? "" : m.getText()));
        }
        return Result.success(entries);
    }

    /** 简洁的历史条目 DTO,跟旧 TurnRecord 字段对齐(role/content)。 */
    public record HistoryEntry(String role, String content) {}
}
