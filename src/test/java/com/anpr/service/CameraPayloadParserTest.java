package com.anpr.service;

import com.anpr.model.PlateInfo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Same inputs → same results as the old Python extract_plate_info / extract_picture_base64 / get_camera_ip.
 */
class CameraPayloadParserTest {

    private final CameraPayloadParser parser = new CameraPayloadParser();
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s);
    }

    @Test
    void cpPlusPayload_plateConfidenceAndTime() throws Exception {
        PlateInfo info = parser.extractPlateInfo(json(
                "{\"Picture\":{\"Plate\":{\"PlateNumber\":\"ka 22-a 5084\",\"Confidence\":81},"
                        + "\"SnapInfo\":{\"SnapTime\":\"2026-04-15 17:39:28.456\"}}}"));
        assertEquals("KA22A5084", info.getPlateNumber());
        assertEquals(0.81, info.getConfidenceScore(), 0.0001);
        assertEquals("2026-04-15T17:39:28", info.getPictureTime());
    }

    @Test
    void noplateValues_giveNullPlate() throws Exception {
        for (String p : new String[]{"noplate", "UNKNOWN", "null", "0", "AB1", ""}) {
            PlateInfo info = parser.extractPlateInfo(json(
                    "{\"Picture\":{\"Plate\":{\"PlateNumber\":\"" + p + "\",\"Confidence\":0}}}"));
            assertNull(info.getPlateNumber(), "plate '" + p + "' must be treated as unreadable");
        }
    }

    @Test
    void fallbackFields_plateTextAndRootPlateNumber() throws Exception {
        assertEquals("MH12AB1234", parser.extractPlateInfo(json(
                "{\"Picture\":{\"Plate\":{\"PlateText\":\"MH12AB1234\"}}}")).getPlateNumber());
        assertEquals("DL01C9999", parser.extractPlateInfo(json(
                "{\"PlateNumber\":\"DL01C9999\"}")).getPlateNumber());
        assertEquals("GJ05XY4321", parser.extractPlateInfo(json(
                "{\"Plate\":{\"LicensePlate\":\"GJ05XY4321\"}}")).getPlateNumber());
    }

    @Test
    void confidence_fractionKept_badValueBecomesZero_accurateTimeUsed() throws Exception {
        PlateInfo a = parser.extractPlateInfo(json(
                "{\"Picture\":{\"Plate\":{\"PlateNumber\":\"RJ14AB1234\",\"Confidence\":0.937},"
                        + "\"SnapInfo\":{\"AccurateTime\":\"2026-01-02 03:04:05\"}}}"));
        assertEquals(0.94, a.getConfidenceScore(), 0.0001);
        assertEquals("2026-01-02T03:04:05", a.getPictureTime());

        PlateInfo b = parser.extractPlateInfo(json(
                "{\"Picture\":{\"Plate\":{\"PlateNumber\":\"RJ14AB1234\",\"Confidence\":\"abc\"}}}"));
        assertEquals(0.0, b.getConfidenceScore(), 0.0001);
        assertNotNull(b.getPictureTime()); // server time
    }

    @Test
    void image_priorityOrder() throws Exception {
        assertEquals("PLATE", parser.extractPictureBase64(json(
                "{\"Picture\":{\"PlatePic\":{\"PicData\":\"PLATE\"},\"VehiclePic\":{\"Content\":\"VEH\"}}}")));
        assertEquals("VEH", parser.extractPictureBase64(json(
                "{\"Picture\":{\"VehiclePic\":{\"Content\":\"VEH\"},\"NormalPic\":{\"Content\":\"NORM\"}}}")));
        assertEquals("COMB", parser.extractPictureBase64(json(
                "{\"Picture\":{\"CombinPic\":[{\"Content\":\"COMB\"}],\"NormalPic\":{\"Content\":\"NORM\"}}}")));
        assertEquals("NORM", parser.extractPictureBase64(json(
                "{\"Picture\":{\"NormalPic\":{\"Content\":\"NORM\"},\"CutoutPic\":{\"Content\":\"CUT\"}}}")));
        assertEquals("ROOT", parser.extractPictureBase64(json("{\"PicData\":\"ROOT\"}")));
        assertNull(parser.extractPictureBase64(json("{\"Picture\":{}}")));
    }

    @Test
    void cameraIp_resolutionOrder() throws Exception {
        JsonNode body = json("{\"camera_ip\":\"10.0.0.9\"}");
        assertEquals("10.0.0.1", parser.resolveCameraIp("10.0.0.1", "10.0.0.2", "10.0.0.3", body, "10.0.0.4"));
        assertEquals("10.0.0.9", parser.resolveCameraIp(null, "10.0.0.2", "10.0.0.3", body, "10.0.0.4"));
        assertEquals("10.0.0.2", parser.resolveCameraIp(null, "10.0.0.2, 1.1.1.1", "10.0.0.3", json("{}"), "10.0.0.4"));
        assertEquals("10.0.0.3", parser.resolveCameraIp(null, null, "10.0.0.3", json("{}"), "10.0.0.4"));
        assertEquals("10.0.0.4", parser.resolveCameraIp(null, null, "127.0.0.1", json("{}"), "10.0.0.4"));
        assertEquals("0:0:0:0:0:0:0:1", parser.resolveCameraIp(null, null, "0:0:0:0:0:0:0:1", json("{}"), ""));
    }

    @Test
    void cloudReceiver_cameraIpFromDeviceId_whenItIsAnIp() throws Exception {
        // behind NAT: X-Forwarded-For is the plant's public IP; ITSAPI Device ID = camera IP
        JsonNode body = json("{\"Picture\":{\"SnapInfo\":{\"DeviceID\":\"172.168.1.245\"}}}");
        assertEquals("172.168.1.245", parser.resolveCameraIp(null, "103.21.4.9:51234", "169.254.1.1", body, ""));

        // normal UUID device id → ignored, old behaviour
        JsonNode uuid = json("{\"Picture\":{\"SnapInfo\":{\"DeviceID\":\"2fc476c5-b233-dd7b-ae9c-b0\"}}}");
        assertEquals("10.0.0.3", parser.resolveCameraIp(null, null, "10.0.0.3", uuid, ""));

        // explicit header still wins (Postman)
        assertEquals("10.0.0.1", parser.resolveCameraIp("10.0.0.1", null, null, body, ""));
    }

    @Test
    void forwardedFor_portRemoved() throws Exception {
        assertEquals("103.21.4.9", parser.resolveCameraIp(null, "103.21.4.9:51234", "169.254.1.1", json("{}"), ""));
        assertEquals("103.21.4.9", parser.resolveCameraIp(null, "103.21.4.9, 10.0.0.1", null, json("{}"), ""));
    }
}
