package com.hmoob.supportcopilot.intent.config;

import com.hmoob.supportcopilot.domain.entity.Intent;
import com.hmoob.supportcopilot.domain.entity.SlotDefinition;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Getter
@Component
public class IntentCatalogLoader {

    @Value("${agent.intent.catalog-path:classpath:intent-catalog.yaml}")
    public Resource catalogResource;

    private final Map<String, Intent> intentMap = new HashMap<>();
    private final List<Intent> intentList = new ArrayList<>();

    public void load() {
        try (InputStream is = catalogResource.getInputStream()) {
            Yaml yaml = new Yaml(new Constructor(Map.class, new LoaderOptions()));
            Map<String, Object> root = yaml.load(is);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> intents = (List<Map<String, Object>>) root.get("intents");

            for (Map<String, Object> item : intents) {
                Intent intent = mapToIntent(item);
                intentMap.put(intent.getId(), intent);
                intentList.add(intent);
            }
            log.info("Intent catalog loaded, count={}", intentList.size());
        } catch (Exception e) {
            log.error("Failed to load intent catalog", e);
            throw new IllegalStateException("Intent catalog load failed", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Intent mapToIntent(Map<String, Object> item) {
        Intent intent = new Intent();
        intent.setId((String) item.get("id"));
        intent.setName((String) item.get("name"));
        intent.setDescription((String) item.get("description"));

        String domainStr = (String) item.getOrDefault("domain", "UNKNOWN");
        intent.setDomain(BusinessDomainEnum.valueOf(domainStr));

        intent.setKeywords((List<String>) item.getOrDefault("keywords", List.of()));
        intent.setExamples((List<String>) item.getOrDefault("examples", List.of()));
        intent.setRepresentativeQueries((List<String>) item.getOrDefault("representative_queries", List.of()));

        List<Map<String, Object>> slotMaps = (List<Map<String, Object>>) item.getOrDefault("required_slots", List.of());
        List<SlotDefinition> slots = new ArrayList<>();
        for (Map<String, Object> sm : slotMaps) {
            SlotDefinition sd = new SlotDefinition();
            sd.setName((String) sm.get("name"));
            sd.setDescription((String) sm.get("description"));
            sd.setClarifyingQuestion((String) sm.get("clarifying_question"));
            slots.add(sd);
        }
        intent.setRequiredSlots(slots);

        Boolean needsWeb = (Boolean) item.get("needs_web_search");
        intent.setNeedsWebSearch(needsWeb != null && needsWeb);

        return intent;
    }

    public Intent getIntent(String id) {
        return intentMap.get(id);
    }
}
