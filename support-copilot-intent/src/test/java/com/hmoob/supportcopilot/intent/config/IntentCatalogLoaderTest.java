package com.hmoob.supportcopilot.intent.config;

import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentCatalogLoaderTest {

    private IntentCatalogLoader loader;

    @BeforeEach
    void setUp() {
        loader = new IntentCatalogLoader();
        loader.catalogResource = new ClassPathResource("intent-catalog.yaml");
        loader.load();
    }

    @Test
    void load_returnsAllIntents() {
        List<Intent> list = loader.getIntentList();
        assertEquals(7, list.size(), "应有 7 个意图");
    }

    @Test
    void getIntent_byId_returnsCorrectIntent() {
        Intent intent = loader.getIntent("intent_aftersales_troubleshoot");
        assertNotNull(intent);
        assertEquals("故障排查", intent.getName());
        assertEquals(BusinessDomainEnum.AFTERSALES, intent.getDomain());
    }

    @Test
    void getIntent_unknownId_returnsNull() {
        Intent intent = loader.getIntent("nonexistent");
        assertNull(intent);
    }

    @Test
    void getIntentList_containsAllThreeDomains() {
        List<Intent> list = loader.getIntentList();
        boolean hasAftersales = list.stream().anyMatch(i -> i.getDomain() == BusinessDomainEnum.AFTERSALES);
        boolean hasTech = list.stream().anyMatch(i -> i.getDomain() == BusinessDomainEnum.TECH);
        boolean hasProduct = list.stream().anyMatch(i -> i.getDomain() == BusinessDomainEnum.PRODUCT);
        assertTrue(hasAftersales);
        assertTrue(hasTech);
        assertTrue(hasProduct);
    }
}
