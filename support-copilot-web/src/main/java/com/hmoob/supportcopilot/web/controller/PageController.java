package com.hmoob.supportcopilot.web.controller;

import com.hmoob.supportcopilot.common.config.BrandProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 页面控制器:返回 chat 对话页(Freemarker 模板)。
 *
 * <p>REST 接口仍在 {@link ChatController}(/api/chat/*);本控制器只负责渲染 HTML 页面,
 * 把 {@link BrandProperties#getAssistantName()} 注入模板供动态品牌显示。</p>
 */
@Controller
@RequiredArgsConstructor
public class PageController {

    private final BrandProperties brand;

    @GetMapping("/")
    public String chatPage(Model model) {
        model.addAttribute("assistantName", brand.getAssistantName());
        return "chat";
    }
}
