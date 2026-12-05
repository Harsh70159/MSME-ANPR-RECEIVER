package com.anpr.controller;

import com.anpr.service.CameraEventService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end: camera pushes straight to Java (no Python) →
 * dedup → raw JSON + image on disk → vehicle record in records.jsonl → /get_vehicle.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CameraEventFlowTest {

    /** small real JPEG (160x48) */
    static final String JPEG_B64 = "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";

    /** unique plates per run, so leftover records from an earlier "mvn test" today do not change the counts */
    static final String R = String.valueOf(1000 + new java.util.Random().nextInt(9000));
    static final String P1 = "RJ14AB" + R;
    static final String P2 = "MH12DE" + R;
    static final String P3 = "KA01EF" + R;
    static final String P4 = "GJ05GH" + R;
    static final String P5 = "UP16IJ" + R;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CameraEventService cameraEventService;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void resetDedup() {
        cameraEventService.resetDeduplication();
    }

    static String cpPlus(String plate, int conf, String snapTime, boolean withImage) {
        return "{\"Picture\":{"
                + "\"Plate\":{\"PlateNumber\":\"" + plate + "\",\"Confidence\":" + conf + "},"
                + "\"SnapInfo\":{\"DeviceID\":\"2fc476c5-b233-dd7b-ae9c-b0\",\"SnapTime\":\"" + snapTime + "\"}"
                + (withImage ? ",\"VehiclePic\":{\"Content\":\"" + JPEG_B64 + "\"}" : "")
                + "}}";
    }

    private void push(String cameraIp, String body) throws Exception {
        mockMvc.perform(post("/NotificationInfo/TollgateInfo")
                        .header("X-Camera-IP", cameraIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.Result").value(true))
                .andExpect(jsonPath("$.Code").value(0))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.Message").value("Success"));
    }

    /** waits (record saving runs in the background) and returns today's records for the plate */
    private JsonNode waitForRecords(String plate, int expected) throws Exception {
        JsonNode body = null;
        for (int i = 0; i < 50; i++) {
            String json = mockMvc.perform(get("/api/anpr/cameras/vehicles").param("vehicleNumber", plate))
                    .andReturn().getResponse().getContentAsString();
            body = mapper.readTree(json);
            if (body.path("count").asInt() >= expected) return body;
            Thread.sleep(100);
        }
        return body;
    }

    @Test
    void plateWithImage_savesRawJsonImageAndVehicleRecord() throws Exception {
        push("192.168.1.54", cpPlus(P1, 87, "2026-11-21 10:00:01", true));

        JsonNode recs = waitForRecords(P1, 1);
        assertEquals(1, recs.path("count").asInt());
        JsonNode rec = recs.path("data").get(0);
        assertEquals("UCC", rec.path("plantCode").asText());          // from camera mapping
        assertEquals("YARD_IN", rec.path("plantStage").asText());
        assertEquals("192.168.1.54", rec.path("cameraIp").asText());
        assertEquals(0.87, rec.path("confidenceScore").asDouble(), 0.0001);
        assertEquals("2026-11-21T10:00:01", rec.path("pictureTime").asText());
        assertTrue(Files.exists(Paths.get(rec.path("platePicturePath").asText())), "record image saved");

        // raw camera JSON + raw camera image in the per-camera folders
        String status = mockMvc.perform(get("/api/anpr/camera-events/status"))
                .andReturn().getResponse().getContentAsString();
        String jsonFile = null;
        for (JsonNode e : mapper.readTree(status).path("latestEvents")) {
            if ("192.168.1.54".equals(e.path("cameraIp").asText())) jsonFile = e.path("jsonFile").asText();
        }
        assertNotNull(jsonFile);
        assertTrue(Files.exists(Paths.get(jsonFile)), "raw json saved");
        assertTrue(jsonFile.replace('\\', '/').contains("event_json/192.168.1.54/anpr_event_192_168_1_54_"));
        String img = jsonFile.replace("event_json", "event_images").replace(".json", ".jpg");
        for (int i = 0; i < 30 && !Files.exists(Paths.get(img)); i++) Thread.sleep(100);
        assertTrue(Files.exists(Paths.get(img)), "raw image saved");
    }

    @Test
    void samePlateWithinCooldown_savedOnlyOnce() throws Exception {
        push("192.168.1.60", cpPlus(P2, 90, "2026-11-21 10:00:02", false));
        push("192.168.1.60", cpPlus(P2, 91, "2026-11-21 10:00:05", false)); // 3s later → duplicate
        push("192.168.1.60", cpPlus(P2, 91, "2026-11-21 10:00:02", false)); // same snapshot again

        waitForRecords(P2, 1);
        Thread.sleep(300);
        assertEquals(1, waitForRecords(P2, 1).path("count").asInt());

        // another camera may report the same vehicle
        push("192.168.1.61", cpPlus(P2, 90, "2026-11-21 10:00:06", false));
        assertEquals(2, waitForRecords(P2, 2).path("count").asInt());
    }

    @Test
    void unmappedCamera_usesDefaultPlant() throws Exception {
        push("10.9.9.9", cpPlus(P3, 75, "2026-11-21 10:00:03", false));
        JsonNode rec = waitForRecords(P3, 1).path("data").get(0);
        assertEquals("TESTPLANT", rec.path("plantCode").asText());
        assertEquals("NA", rec.path("plantStage").asText());
        assertTrue(rec.path("platePicturePath").isNull());
    }

    @Test
    void getVehicle_returnsFreshPlateOnce() throws Exception {
        push("192.168.1.70", cpPlus(P4, 93, "2026-11-21 10:00:04", false));

        mockMvc.perform(post("/get_vehicle").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"camera_ip\":\"192.168.1.70\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.camera_ip").value("192.168.1.70"))
                .andExpect(jsonPath("$.Confidence").value(93))
                .andExpect(jsonPath("$.PlateNumber").value(P4));

        // already consumed
        mockMvc.perform(post("/get_vehicle").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"camera_ip\":\"192.168.1.70\"}"))
                .andExpect(jsonPath("$.status").value("not_detected"))
                .andExpect(jsonPath("$.PlateNumber").isEmpty());
    }

    @Test
    void noplate_isNotSaved_andGetVehicleSaysNotDetected() throws Exception {
        push("192.168.1.80", cpPlus("noplate", 0, "2026-11-21 10:00:05", true));

        mockMvc.perform(get("/get_vehicle").param("camera_ip", "192.168.1.80"))
                .andExpect(jsonPath("$.status").value("not_detected"));
        Thread.sleep(300);
        assertEquals(0, waitForRecords("NOPLATE", 0).path("count").asInt());
    }

    @Test
    void invalidJson_stillAcknowledged() throws Exception {
        mockMvc.perform(post("/NotificationInfo/TollgateInfo").content("not json {"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.Result").value(true));
    }

    @Test
    void otherCameraPaths_areHandledToo() throws Exception {
        mockMvc.perform(post("/NotificationInfo/TrafficViolation")
                        .header("X-Camera-IP", "192.168.1.90")
                        .content(cpPlus(P5, 80, "2026-11-21 10:00:06", false)))
                .andExpect(status().isOk());
        assertEquals(1, waitForRecords(P5, 1).path("count").asInt());
    }
}
