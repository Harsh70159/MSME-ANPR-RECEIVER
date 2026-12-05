package com.anpr.controller;

import com.anpr.service.CameraEventService;
import com.anpr.service.PlateEventProcessor;
import com.anpr.websocket.AnprWebSocketHandler;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AnprController {

    private static final Logger logger = LoggerFactory.getLogger(AnprController.class);

    @Autowired
    private PlateEventProcessor plateEventProcessor;

    @Autowired
    private AnprWebSocketHandler webSocketHandler;

    @Autowired
    private CameraEventService cameraEventService;

    /**
     *  Camera pushes plate + image here (this replaces the old Python ANPR_Server.exe)
     * Camera setting: ANPR Image Interface = /NotificationInfo/TollgateInfo
     * Camera automatically POSTs when vehicle detected.
     *
     * Two things happen with every push:
     *   1. CameraEventService — dedup, raw JSON + image to disk, vehicle record saved
     *      (records.jsonl → central sync), latest event kept for POST /get_vehicle
     *   2. PlateEventProcessor — WebSocket broadcast to the React UI + validation API
     */
    @PostMapping({
            "/NotificationInfo/TollgateInfo",
            "/NotificationInfo/TrafficViolat",
            "/NotificationInfo/TrafficViolation",
            "/NotificationInfo/ParkingInfo"
    })
    public ResponseEntity<Map<String, Object>> tollgateInfo(
            HttpServletRequest request) throws IOException {

        byte[] rawBytes = IOUtils.toByteArray(request.getInputStream());

        logger.info("CP PLUS EVENT on {} from {} - {} bytes",
                request.getRequestURI(), request.getRemoteAddr(), rawBytes.length);

        // A plate push means the camera is alive, even if no KeepAlive has arrived
        webSocketHandler.recordKeepAlive();

        // 1. Save event + vehicle record (was the Python service's job)
        try {
            cameraEventService.handlePush(rawBytes,
                    request.getHeader("X-Camera-IP"),
                    request.getHeader("X-Forwarded-For"),
                    request.getRemoteAddr());
        } catch (Exception e) {
            // never fail the camera — it would keep re-sending
            logger.error("[EVENT PROCESSING ERROR] {}", e.getMessage(), e);
        }

        // 2. WebSocket UI + validation path (unchanged)
        plateEventProcessor.processPlateEvent(rawBytes);

        return ResponseEntity.ok(successResponse());
    }

    /**
     *  Camera sends heartbeat here
     * Camera setting: Heartbeat Interface = /NotificationInfo/KeepAlive
     * Camera automatically POSTs periodically
     */
    @PostMapping("/NotificationInfo/KeepAlive")
    public ResponseEntity<Map<String, Object>> keepAlive(
            HttpServletRequest request) {
        logger.info("[CAMERA PING] KeepAlive received from {}", request.getRemoteAddr());

        //  Record timestamp — AnprValidationService STEP 1 uses this
        webSocketHandler.recordKeepAlive();

        return ResponseEntity.ok(successResponse());
    }

    /**
     * Camera sends device info here
     * Camera setting: Basic Info Interface = /NotificationInfo/DeviceInfo
     */
    @PostMapping("/NotificationInfo/DeviceInfo")
    public ResponseEntity<Map<String, Object>> deviceInfo(
            HttpServletRequest request) {
        logger.info("[CAMERA PING] DeviceInfo received from {}", request.getRemoteAddr());
        return ResponseEntity.ok(successResponse());
    }

    /**
     *  Manual trigger for testing without real camera
     * POST /api/manual-trigger/gate1
     * Body: { "plate": "RJ14AB1234" }
     */
    @PostMapping("/api/manual-trigger/{cameraId}")
    public ResponseEntity<Map<String, Object>> manualTrigger(
            @PathVariable String cameraId,
            @RequestBody(required = false) Map<String, String> body) {

        String plate = (body != null && body.containsKey("plate"))
                ? body.get("plate").toUpperCase().trim()
                : "TEST0001";

        // Simulate KeepAlive so camera appears alive
        webSocketHandler.recordKeepAlive();

        String fakeRaw = String.format(
                "{\"PlateNumber\":\"%s\",\"Accuracy\":99," +
                "\"VehicleType\":\"Car\",\"ANPRDirection\":\"Entry\"," +
                "\"DeviceID\":\"2fc476c5-b233-dd7b-ae9c-b0\"}",
                plate);

        plateEventProcessor.processPlateEvent(fakeRaw.getBytes());

        Map<String, Object> response = new HashMap<>();
        response.put("Response", "Manual Trigger Injected: " + plate);
        return ResponseEntity.ok(response);
    }

    /**
     * Catch-all only for camera pushes under /NotificationInfo/**.
     * (Previously "/**" — that also swallowed the WebSocket /ws/anpr handshake and every unknown URL.)
     * Logged at INFO so you can see which path the camera is actually posting to.
     */
    @RequestMapping(value = "/NotificationInfo/**", method = {
            RequestMethod.POST, RequestMethod.PUT
    })
    public ResponseEntity<Map<String, Object>> cameraCatchAll(
            HttpServletRequest request) {
        logger.info("Camera push on unhandled path: {} {} from {}",
                request.getMethod(), request.getRequestURI(), request.getRemoteAddr());
        return ResponseEntity.ok(successResponse());
    }

    /**
     * ACK for the camera. Contains both the old Java keys (Code/Message) and the keys the
     * Python service used to send (Result/code/message), so every camera firmware is happy.
     */
    private Map<String, Object> successResponse() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("Result", true);
        r.put("Code", 0);
        r.put("Message", "Success");
        r.put("code", 0);
        r.put("message", "Success");
        return r;
    }
}
