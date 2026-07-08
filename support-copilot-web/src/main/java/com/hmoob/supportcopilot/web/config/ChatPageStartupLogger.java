package com.hmoob.supportcopilot.web.config;

import com.hmoob.supportcopilot.common.config.BrandProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Web server 就绪后,在控制台打印对话页访问地址。
 *
 * <p>用 {@link ServletWebServerInitializedEvent} 而非固定读 {@code server.port},
 * 这样端口被占用时通过 {@code --server.port=18080} 改的实际端口也能正确反映。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatPageStartupLogger {

    private final BrandProperties brand;

    @EventListener(ServletWebServerInitializedEvent.class)
    public void onWebServerReady(ServletWebServerInitializedEvent event) {
        int port = event.getWebServer().getPort();
        log.info("{} 智能客服已就绪 → 对话页面: http://localhost:{}/",
                brand.getAssistantName(), port);
    }
}
