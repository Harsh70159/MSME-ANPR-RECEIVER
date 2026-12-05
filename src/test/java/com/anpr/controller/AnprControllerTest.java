package com.anpr.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnprControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void keepAlive_returns200() throws Exception {
        mockMvc.perform(post("/NotificationInfo/KeepAlive"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.Code").value(0))
               .andExpect(jsonPath("$.Message").value("Success"));
    }

    @Test
    void deviceInfo_returns200() throws Exception {
        mockMvc.perform(post("/NotificationInfo/DeviceInfo"))
               .andExpect(status().isOk());
    }

    @Test
    void manualTrigger_withPlate_returnsInjectedPlate() throws Exception {
        mockMvc.perform(post("/api/manual-trigger/gate1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plate\":\"RJ14AB1234\"}"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.Response").value("Manual Trigger Injected: RJ14AB1234"));
    }

    @Test
    void manualTrigger_withoutBody_usesDefaultPlate() throws Exception {
        mockMvc.perform(post("/api/manual-trigger/gate1"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.Response").value("Manual Trigger Injected: TEST0001"));
    }

    @Test
    void tollgateInfo_withCpPlusPayload_returns200() throws Exception {
        String cpPlusPayload = "{"
                + "  \"Picture\": {"
                + "    \"Plate\": { \"PlateNumber\": \"KA22A5084\", \"Confidence\": 81 },"
                + "    \"SnapInfo\": { \"DeviceID\": \"2fc476c5-b233-dd7b-ae9c-b0\", \"SnapTime\": \"2026-04-15 17:39:28\" }"
                + "  }"
                + "}";

        mockMvc.perform(post("/NotificationInfo/TollgateInfo")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cpPlusPayload))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.Code").value(0));
    }
}
