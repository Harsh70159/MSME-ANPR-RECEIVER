package com.anpr.controller;

import com.anpr.model.PlateInfo;
import com.anpr.service.CameraEventRecordService;
import com.anpr.service.CameraEventService;
import com.anpr.service.CameraPayloadParser;
import com.anpr.service.SvgTripService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Postman testing of the camera flow — runs EXACTLY the same code as a real camera push
 * (CameraEventService.handlePush → CameraEventRecordService.processDetailed), only it waits
 * and returns what happened instead of a bare camera ACK.
 *
 *   POST /api/anpr/svg/send          (alias: POST /api/anpr/test/camera-push)
 *
 *   a) short body — converted to the camera's JSON format:
 *        { "vehicleNumber": "UP32RN5761", "cameraIp": "10.236.250.205",
 *          "imageBase64": "/9j/4AAQ...", "confidenceScore": 0.9, "force": true }
 *
 *   b) the camera's own JSON (copy of a real push) + header X-Camera-IP or "cameraIp" in the body:
 *        { "Picture": { "Plate": {...}, "SnapInfo": {...}, "VehiclePic": { "Content": "..." } } }
 *
 *   "force": true  → forget this plate's 60 s duplicate filter and 30 min SVG success guard first,
 *                    so the same vehicle can be tested again (a real camera never sends this).
 *
 *   GET  /api/anpr/svg/results         last 50 SVG calls
 *   POST /api/anpr/svg/reset-cooldown  forget all SVG success guards
 */
@RestController
public class SvgTestController {

    private static final DateTimeFormatter SNAP_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SvgTripService svgTripService;
    private final CameraEventService cameraEventService;
    private final CameraPayloadParser parser;
    private final ObjectMapper mapper = new ObjectMapper();

    public SvgTestController(SvgTripService svgTripService, CameraEventService cameraEventService,
                             CameraPayloadParser parser) {
        this.svgTripService = svgTripService;
        this.cameraEventService = cameraEventService;
        this.parser = parser;
    }

    @PostMapping({"/api/anpr/svg/send", "/api/anpr/test/camera-push"})
    public ResponseEntity<Map<String, Object>> send(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "X-Camera-IP", required = false) String headerCameraIp) throws Exception {

        Map<String, Object> r = new LinkedHashMap<>();

        String cameraIp = firstNonBlank(str(body, "cameraIp"), str(body, "ipAddress"), headerCameraIp);
        if (cameraIp == null) {
            r.put("success", false);
            r.put("error", "cameraIp is required (body \"cameraIp\" or header X-Camera-IP)");
            return ResponseEntity.badRequest().body(r);
        }

        // ── camera JSON: as sent, or built from the short body ───────────────
        Map<String, Object> cameraJson;
        if (body.get("Picture") instanceof Map) {
            cameraJson = new LinkedHashMap<>(body);
            cameraJson.remove("cameraIp");
            cameraJson.remove("ipAddress");
            cameraJson.remove("force");
        } else {
            String plate = str(body, "vehicleNumber");
            if (plate == null) {
                r.put("success", false);
                r.put("error", "vehicleNumber is required (or send the camera JSON with \"Picture\")");
                return ResponseEntity.badRequest().body(r);
            }
            cameraJson = buildCameraJson(plate, body.get("confidenceScore"), str(body, "imageBase64"));
        }
        byte[] raw = mapper.writeValueAsBytes(cameraJson);

        // ── "force": forget this plate's duplicate filter + SVG success guard ─
        if (Boolean.TRUE.equals(body.get("force")) || "true".equalsIgnoreCase(String.valueOf(body.get("force")))) {
            PlateInfo info = parser.extractPlateInfo(mapper.readTree(raw));
            cameraEventService.forget(cameraIp, info.getPlateNumber());
            svgTripService.forgetSuccess(info.getPlateNumber(), cameraIp);
            r.put("force", "duplicate filter and SVG success guard cleared for " + info.getPlateNumber());
        }

        // ── SAME pipeline as the real camera, but wait for the result ────────
        CameraEventService.PushResult push = cameraEventService.handlePush(raw, cameraIp, null, "postman", true);

        r.put("outcome", push.getOutcome());
        r.put("cameraIp", push.getCameraIp());
        r.put("plate", push.getPlateInfo());
        r.put("rawJsonFile", push.getJsonFile());

        CameraEventRecordService.DetectionResult d = push.getDetection();
        switch (push.getOutcome()) {
            case DUPLICATE:
                r.put("success", false);
                r.put("message", "Same plate from this camera within the duplicate window - ignored exactly like a real "
                        + "camera repeat. Send \"force\": true or POST /api/anpr/camera-events/reset to test again.");
                return ResponseEntity.ok(r);
            case INVALID:
            case DISABLED:
                r.put("success", false);
                r.put("message", "Camera JSON invalid or camera events disabled");
                return ResponseEntity.ok(r);
            default:
                break;
        }

        if (d != null) {
            Map<String, Object> image = new LinkedHashMap<>();
            image.put("saved", d.getEventImagePath());
            image.put("bytes", d.getImageBytes());
            if (d.getImageError() != null) image.put("error", d.getImageError());
            r.put("image", image);
            r.put("svg", d.getSvg());
            r.put("localRecord", d.getSavedRecord());
            if (d.getRecordError() != null) r.put("localRecordError", d.getRecordError());
            r.put("centralSync", d.getSavedRecord() != null
                    ? "queued - CentralSyncService sends records.jsonl to central every anpr.central-sync.interval-ms"
                    : "not queued (no local record)");
        }
        r.put("success", d != null && d.getSvg() != null && "SUCCESS".equalsIgnoreCase(d.getSvg().getStatus()));
        return ResponseEntity.ok(r);
    }

    /** Same shape the CP Plus camera sends */
    private static Map<String, Object> buildCameraJson(String plate, Object confidence, String imageBase64) {
        double conf = confidence instanceof Number ? ((Number) confidence).doubleValue() : 0.9;
        Map<String, Object> plateObj = new LinkedHashMap<>();
        plateObj.put("PlateNumber", plate);
        plateObj.put("Confidence", conf <= 1.0 ? Math.round(conf * 100) : Math.round(conf));
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("DeviceID", "postman-test");
        snap.put("SnapTime", LocalDateTime.now().format(SNAP_FMT));
        Map<String, Object> picture = new LinkedHashMap<>();
        picture.put("Plate", plateObj);
        picture.put("SnapInfo", snap);
        if (imageBase64 != null && !imageBase64.trim().isEmpty()) {
            Map<String, Object> veh = new LinkedHashMap<>();
            veh.put("Content", imageBase64);
            picture.put("VehiclePic", veh);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("Picture", picture);
        return root;
    }

    @GetMapping("/api/anpr/svg/results")
    public Map<String, Object> results() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("settings", svgTripService.settings());
        r.put("results", svgTripService.recentResults());
        return r;
    }

    @PostMapping("/api/anpr/svg/reset-cooldown")
    public Map<String, Object> resetCooldown() {
        svgTripService.resetCooldown();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        r.put("message", "SVG success-cooldown cleared");
        return r;
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlank(String... v) {
        for (String s : v) if (s != null && !s.trim().isEmpty()) return s.trim();
        return null;
    }

}
