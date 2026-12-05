package com.anpr.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CameraVehicleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private static final String VALID_BODY =
            "{"
          + "\"vehicleNumber\":\"PB08GH7788\","
          + "\"plantCode\":\"UCC\","
          + "\"cameraIp\":\"192.168.1.54\","
          + "\"confidenceScore\":0.97,"
          + "\"pictureTime\":\"2026-09-22T18:30:00\","
          + "\"plantStage\":\"YARD_IN\","
          + "\"platePicture\":\"data:image/jpeg;base64,/9j/4AAQSkZJRgABAQAAAQABAAD/2Q==\""
          + "}";

    @Test
    void validPayload_isSaved() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
               .andExpect(status().isCreated())
               .andExpect(jsonPath("$.success").value(true))
               .andExpect(jsonPath("$.data.vehicleNumber").value("PB08GH7788"))
               .andExpect(jsonPath("$.data.platePicturePath").exists());
    }

    @Test
    void missingVehicleNumber_returns400() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"plantCode\":\"UCC\",\"cameraIp\":\"1.1.1.1\",\"plantStage\":\"YARD_IN\"}"))
               .andExpect(status().isBadRequest())
               .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void missingPlantCode_resolvedFromCameraIp() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleNumber\":\"PB08GH7788\",\"cameraIp\":\"192.168.1.54\"}"))
               .andExpect(status().isCreated())
               .andExpect(jsonPath("$.data.plantCode").value("UCC"))
               .andExpect(jsonPath("$.data.plantStage").value("YARD_IN"));
    }

    @Test
    void cameraStyleTimeAndPercentConfidence_areAccepted() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleNumber\":\"PB08GH7788\",\"cameraIp\":\"192.168.1.54\","
                               + "\"confidenceScore\":81,\"pictureTime\":\"2026-09-22 18:30:00\"}"))
               .andExpect(status().isCreated())
               .andExpect(jsonPath("$.data.confidenceScore").value(0.81))
               .andExpect(jsonPath("$.data.pictureTime").value("2026-09-22T18:30:00"));
    }

    @Test
    void unmappedCamera_usesDefaultPlant() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleNumber\":\"PB08GH7788\",\"cameraIp\":\"10.0.0.99\"}"))
               .andExpect(status().isCreated())
               .andExpect(jsonPath("$.data.plantCode").value("TESTPLANT"))
               .andExpect(jsonPath("$.data.plantStage").value("NA"));
    }

    @Test
    void getVehicles_returnsSavedRecord() throws Exception {
        mockMvc.perform(post("/api/anpr/cameras/vehicles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY))
               .andExpect(status().isCreated());

        mockMvc.perform(get("/api/anpr/cameras/vehicles")
                        .param("plantCode", "UCC")
                        .param("vehicleNumber", "PB08GH7788")
                        .param("includeImage", "true"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.success").value(true))
               .andExpect(jsonPath("$.data[0].vehicleNumber").value("PB08GH7788"))
               .andExpect(jsonPath("$.data[0].platePicture").exists());
    }

    @Test
    void getVehicles_badDate_returns400() throws Exception {
        mockMvc.perform(get("/api/anpr/cameras/vehicles").param("date", "09-10-2026"))
               .andExpect(status().isBadRequest());
    }
}
