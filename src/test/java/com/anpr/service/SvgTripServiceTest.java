package com.anpr.service;

import com.anpr.config.SvgProperties;
import com.anpr.model.CameraVehicleRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ANPR → SVG forwarding against a tiny fake SVG (/api/anpr/vehicle-event) with basic auth.
 */
class SvgTripServiceTest {

    private HttpServer server;
    private final List<JsonNode> received = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private SvgTripService service;
    private SvgProperties svg;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String expected = "Basic " + Base64.getEncoder().encodeToString("amazin:pw".getBytes(StandardCharsets.UTF_8));
            byte[] out;
            int code;
            if (!expected.equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                code = 401;
                out = new byte[0];
            } else {
                received.add(mapper.readTree(readAll(ex.getRequestBody())));
                paths.add(ex.getRequestURI().getPath());
                code = 200;
                out = ("{\"status\":\"SUCCESS\",\"responseMsg\":\"Trip created successfully\","
                        + "\"stage\":\"YARD_IN\",\"stageLocation\":\"YARD-IN\",\"plantCode\":\"NE03\",\"deviceName\":\"CAMERA 1\"}")
                        .getBytes(StandardCharsets.UTF_8);
            }
            ex.sendResponseHeaders(code, out.length == 0 ? -1 : out.length);
            if (out.length > 0) ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();

        svg = new SvgProperties();
        svg.setEnabled(true);
        svg.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        svg.setUsername("amazin");
        svg.setPassword("pw");
        svg.setRetryDelayMs(10);

        service = new SvgTripService(svg);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static CameraVehicleRequest req(String plate, String ip, String stage) {
        CameraVehicleRequest r = new CameraVehicleRequest();
        r.setVehicleNumber(plate);
        r.setCameraIp(ip);
        r.setPlantCode("N205");
        r.setPlantStage(stage);
        r.setConfidenceScore(0.9);
        return r;
    }

    @Test
    void sendsOnlyCameraData_andReadsSvgAnswer() {
        String img = Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3});
        CameraVehicleRequest q = req("RJ14AB1234", "10.236.250.24", "YARD_IN");
        q.setPictureTime("2026-11-21T10:00:01");
        SvgTripService.SvgCallResult r = service.forwardDetection(q, img);

        assertEquals("SUCCESS", r.getStatus());
        assertEquals("Trip created successfully", r.getResponseMsg());
        assertEquals("YARD_IN", r.getStage());
        assertEquals("CAMERA 1", r.getDeviceName());
        assertEquals("/api/anpr/vehicle-event", paths.get(0));
        JsonNode b = received.get(0);
        assertEquals("RJ14AB1234", b.path("vehicleNumber").asText());
        assertEquals(img, b.path("imageBase64").asText());
        assertEquals("10.236.250.24", b.path("ipAddress").asText());
        assertEquals(0.9, b.path("confidenceScore").asDouble(), 0.0001);
        assertEquals("2026-11-21T10:00:01", b.path("pictureTime").asText());
        assertFalse(b.has("plantCode")); // plant / stage come from deviceMaster in SVG
    }

    @Test
    void samePlateSameCamera_notResentAfterSuccess_otherCameraIs_manualIgnoresCooldown() {
        service.forwardDetection(req("MH12DE2002", "10.236.250.24", "YARD_IN"), null);
        assertEquals("SKIPPED", service.forwardDetection(req("MH12DE2002", "10.236.250.24", "YARD_IN"), null).getStatus());
        assertEquals(1, received.size());

        service.forwardDetection(req("MH12DE2002", "10.236.250.40", "GATE_IN"), null); // gate-in camera
        assertEquals(2, received.size());

        service.forward(req("MH12DE2002", "10.236.250.24", "YARD_IN"), null, null, true);
        assertEquals(3, received.size());
    }

    @Test
    void wrongPassword_isReportedClearly() {
        svg.setPassword("bad");
        SvgTripService.SvgCallResult r = service.forwardDetection(req("GJ05GH4004", "192.168.1.54", "YARD_IN"), null);
        assertEquals("ERROR", r.getStatus());
        assertEquals(Integer.valueOf(401), r.getHttpStatus());
        assertTrue(r.getResponseMsg().contains("anpr.svg.password"));
    }

    @Test
    void disabled_sendsNothing() {
        svg.setEnabled(false);
        assertEquals("SKIPPED", service.forwardDetection(req("UP16IJ5005", "192.168.1.54", "YARD_IN"), null).getStatus());
        assertTrue(received.isEmpty());
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
