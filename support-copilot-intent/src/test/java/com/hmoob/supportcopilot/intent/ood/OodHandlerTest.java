package com.hmoob.supportcopilot.intent.ood;

import com.hmoob.supportcopilot.common.config.BrandProperties;
import com.hmoob.supportcopilot.domain.dto.OodVO;
import com.hmoob.supportcopilot.intent.config.IntentCatalogLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OodHandlerTest {

    private OodHandler handler;

    @BeforeEach
    void setUp() {
        IntentCatalogLoader loader = new IntentCatalogLoader();
        loader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        loader.load();
        // chatClientProvider = null → 走模板兜底路径(覆盖无 ChatClient 的环境)
        handler = new OodHandler(loader, null, null, new BrandProperties());
    }

    @Test
    void handle_returnsReplyWithSupportedDomains() {
        OodVO vo = handler.handle("随便问点啥", "l2_low_similarity");
        assertNotNull(vo.getReply());
        assertTrue(vo.getReply().contains("故障排查"));
        assertTrue(vo.getReply().contains("技术文档"));
        assertTrue(vo.getReply().contains("产品规格"));
    }

    @Test
    void handle_carriesReason() {
        OodVO vo = handler.handle("随便问点啥", "test_reason");
        assertTrue(vo.getReason().contains("test_reason"));
    }

    @Test
    void handle_blankQuery_fallsBackToTemplate() {
        OodVO vo = handler.handle("", "l2_low_similarity");
        assertNotNull(vo.getReply());
        assertTrue(vo.getReply().contains("超出我当前的支持范围"));
    }

    /**
     * 回归守卫:FallbackChatModel 在所有候选都失败后会抛 FallbackException(RuntimeException 子类)。
     * OodHandler 的 catch (Exception) 必须仍然兜住,走 fallbackTemplate —— 此处用同样继承自
     * RuntimeException 的异常模拟"所有候选模型已耗尽"场景,确保模板兜底未来不被破坏。
     */
    @SuppressWarnings("unchecked")
    @Test
    void handle_chatClientThrowsFallbackExhausted_fallsBackToTemplate() {
        IntentCatalogLoader loader = new IntentCatalogLoader();
        loader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        loader.load();

        ChatClient throwingClient = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec spec = mock(ChatClient.ChatClientRequestSpec.class);
        when(throwingClient.prompt()).thenReturn(spec);
        when(spec.user(anyString())).thenReturn(spec);
        when(spec.call()).thenThrow(new RuntimeException("simulated all candidates exhausted"));

        ObjectProvider<ChatClient> throwingProvider = mock(ObjectProvider.class);
        when(throwingProvider.getIfAvailable()).thenReturn(throwingClient);

        OodHandler handlerWithClient = new OodHandler(loader, throwingProvider, null, new BrandProperties());

        OodVO vo = handlerWithClient.handle("用户的问题", "fallback_exhausted");

        assertNotNull(vo.getReply(), "fallback exhausted exception must trigger template reply");
        assertTrue(vo.getReply().contains("超出我当前的支持范围"),
                "template reply should contain the out-of-scope phrase");
    }
}
