package com.anpr.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for PlateParserService — CP Plus payload parsing.
 */
class PlateParserServiceTest {

    private PlateParserService service;

    // Real CP Plus camera payload structure
    private static final String CP_PLUS_PAYLOAD =
        "{"
      + "  \"Picture\": {"
      + "    \"Plate\": {"
      + "      \"PlateNumber\": \"KA22A5084\","
      + "      \"Confidence\": 81"
      + "    },"
      + "    \"SnapInfo\": {"
      + "      \"DeviceID\": \"2fc476c5-b233-dd7b-ae9c-b0\","
      + "      \"SnapTime\": \"2026-04-15 17:39:28\""
      + "    },"
      + "    \"NormalPic\":  { \"Content\": \"/9j/base64vehicleimage==\" },"
      + "    \"CutoutPic\":  { \"Content\": \"/9j/base64plateimage==\" },"
      + "    \"VehiclePic\": { \"Content\": \"/9j/base64wideimage==\" },"
      + "    \"Vehicle\": {"
      + "      \"VehicleType\": \"Car\","
      + "      \"VehicleColor\": \"White\""
      + "    }"
      + "  }"
      + "}";

    private static final String MANUAL_TRIGGER_PAYLOAD =
        "{\"PlateNumber\":\"RJ14AB1234\",\"Accuracy\":99,\"VehicleType\":\"Car\"}";

    @BeforeEach
    void setUp() {
        service = new PlateParserService();
    }

    // ── extractPlate ────────────────────────────────────────────────────

    @Test
    void extractPlate_cpPlusFormat_returnsCorrectPlate() {
        String plate = service.extractPlate(CP_PLUS_PAYLOAD);
        assertEquals("KA22A5084", plate);
    }

    @Test
    void extractPlate_directFormat_fallsBackCorrectly() {
        String plate = service.extractPlate(MANUAL_TRIGGER_PAYLOAD);
        assertEquals("RJ14AB1234", plate);
    }

    @Test
    void extractPlate_emptyPayload_returnsUnknown() {
        String plate = service.extractPlate("{}");
        assertEquals("UNKNOWN", plate);
    }

    @Test
    void extractPlate_invalidJson_returnsUnknown() {
        String plate = service.extractPlate("not-json");
        assertEquals("UNKNOWN", plate);
    }

    @Test
    void extractPlate_uppercasesResult() {
        String lower = CP_PLUS_PAYLOAD.replace("KA22A5084", "ka22a5084");
        String plate = service.extractPlate(lower);
        assertEquals("KA22A5084", plate);
    }

    // ── extractMeta ─────────────────────────────────────────────────────

    @Test
    void extractMeta_cpPlusFormat_returnsConfidence() {
        Map<String, String> meta = service.extractMeta(CP_PLUS_PAYLOAD);
        assertEquals("81", meta.get("confidence"));
    }

    @Test
    void extractMeta_cpPlusFormat_returnsDeviceId() {
        Map<String, String> meta = service.extractMeta(CP_PLUS_PAYLOAD);
        assertEquals("2fc476c5-b233-dd7b-ae9c-b0", meta.get("device_id"));
    }

    @Test
    void extractMeta_cpPlusFormat_returnsSnapTime() {
        Map<String, String> meta = service.extractMeta(CP_PLUS_PAYLOAD);
        assertEquals("2026-04-15 17:39:28", meta.get("timestamp"));
    }

    // ── extractImages ───────────────────────────────────────────────────

    @Test
    void extractImages_cpPlusFormat_allThreeImages() {
        Map<String, String> images = service.extractImages(CP_PLUS_PAYLOAD);
        assertNotNull(images.get("vehicleImage"), "vehicleImage should be present");
        assertNotNull(images.get("numberPlate"),  "numberPlate should be present");
        assertNotNull(images.get("wideView"),     "wideView should be present");
    }

    @Test
    void extractImages_addsDataUriPrefix() {
        Map<String, String> images = service.extractImages(CP_PLUS_PAYLOAD);
        assertTrue(images.get("vehicleImage").startsWith("data:image/jpeg;base64,"));
    }

    @Test
    void extractImages_emptyPayload_returnsNulls() {
        Map<String, String> images = service.extractImages("{}");
        assertNull(images.get("vehicleImage"));
        assertNull(images.get("numberPlate"));
        assertNull(images.get("wideView"));
    }
}
