package com.hmoob.supportcopilot.web.config.chatmodel;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = ChatModelFallbackPropertiesTest.Config.class)
@EnableConfigurationProperties(ChatModelFallbackProperties.class)
class ChatModelFallbackPropertiesTest {

    @SpringBootConfiguration
    static class Config {
    }

    @Autowired
    ChatModelFallbackProperties props;

    @Test
    void defaults_are_sensible() {
        ChatModelFallbackProperties fresh = new ChatModelFallbackProperties();
        assertThat(fresh.isEnabled()).isTrue();
        assertThat(fresh.getPrimaryDefaultModel()).isEqualTo("qwen-max");
        assertThat(fresh.getRetry().getMaxAttempts()).isEqualTo(2);
        assertThat(fresh.getRetry().getInitialBackoffMs()).isEqualTo(500);
        assertThat(fresh.getRetry().getMultiplier()).isEqualTo(2.0);
        assertThat(fresh.getRetry().getJitterMs()).isEqualTo(200);
        assertThat(fresh.getRetry().getRetryableExceptions()).hasSize(3);
    }

    /**
     * Verifies the chains Map setter/getter round-trip works (Lombok-generated).
     *
     * <p>Note: this is NOT a Spring binding test. It only confirms that the
     * getters/setters exist and the Map is mutable, so Spring's relaxed binder
     * has a place to write into. Real binding coverage lives in
     * {@code ChatModelFallbackAutoConfigurationTest}.</p>
     */
    @Test
    void chains_map_setter_roundtrip() {
        ChatModelFallbackProperties props = new ChatModelFallbackProperties();
        ChatModelFallbackProperties.CandidateConfig c =
                new ChatModelFallbackProperties.CandidateConfig();
        c.setProvider("dashscope");
        c.setModel("qwen-plus");
        props.getChains().put("qwen-max", List.of(c));

        assertThat(props.getChains()).containsKey("qwen-max");
        assertThat(props.getChains().get("qwen-max").get(0).getModel()).isEqualTo("qwen-plus");
    }

    /**
     * Verifies the providers Map setter/getter round-trip works (Lombok-generated).
     *
     * <p>Note: this is NOT a Spring binding test. It only confirms that the
     * getters/setters exist and the Map is mutable, so Spring's relaxed binder
     * has a place to write into. Real binding coverage lives in
     * {@code ChatModelFallbackAutoConfigurationTest}.</p>
     */
    @Test
    void providers_map_setter_roundtrip() {
        ChatModelFallbackProperties props = new ChatModelFallbackProperties();
        ChatModelFallbackProperties.ProviderConfig p =
                new ChatModelFallbackProperties.ProviderConfig();
        p.setBaseUrl("https://api.deepseek.com");
        p.setApiKey("sk-test");
        props.getProviders().put("openai-compat", p);

        assertThat(props.getProviders().get("openai-compat").getApiKey()).isEqualTo("sk-test");
    }
}
