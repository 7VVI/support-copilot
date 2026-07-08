package com.hmoob.supportcopilot.web.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ChatSseStreamTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void sse_stream_emitsEvents() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"sessionId\":\"sse1\",\"query\":\"API SDK\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        // Wait briefly for async thread to emit events
        Thread.sleep(1500);

        MvcResult dispatched = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andReturn();

        String body = dispatched.getResponse().getContentAsString();
        // SSE 事件至少包含 intent 和 final
        assertTrue(body.contains("event:intent") || body.contains("event: intent"),
                "Missing intent event. body=" + body);
        assertTrue(body.contains("event:final") || body.contains("event: final"),
                "Missing final event. body=" + body);
        assertTrue(body.contains("intent_tech_doc"),
                "Missing expected intent in body. body=" + body);
    }
}
