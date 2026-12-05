package com.anpr.controller;

import com.anpr.config.CameraEventProperties;
import com.anpr.model.PlateInfo;
import com.anpr.service.CameraEventService;
import com.anpr.service.CameraEventStore;
import com.anpr.service.SvgTripService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Endpoints that used to live in the Python service.
 *
 *   POST /get_vehicle                      { "camera_ip": "192.168.1.54" }
 *        → latest fresh, not-yet-used plate of that camera (same response as Python)
 *
 *   GET  /get_vehicle?camera_ip=192.168.1.54   (same, for quick browser testing)
 *
 *   GET  /api/anpr/camera-events/status    → counters, folders, latest event per camera
 *   POST /api/anpr/camera-events/reset     → forget de-duplication memory + SVG cooldown (testing)
 */
@RestController
public class CameraEventController {

    private static final Logger logger = LoggerFactory.getLogger(CameraEventController.class);

    private final CameraEventStore eventStore;
    private final CameraEventService cameraEventService;
    private final CameraEventProperties props;
    private final SvgTripService svgTripService;

    public CameraEventController(CameraEventStore eventStore,
                                 CameraEventService cameraEventService,
                                 CameraEventProperties props,
                                 SvgTripService svgTripService) {
        this.eventStore = eventStore;
        this.cameraEventService = cameraEventService;
        this.props = props;
        this.svgTripService = svgTripService;
    }

    @PostMapping("/get_vehicle")
    public Map<String, Object> getVehiclePost(@RequestBody(required = false) Map<String, Object> body) {
        String cameraIp = null;
        if (body != null) {
            Object v = body.get("camera_ip") != null ? body.get("camera_ip") : body.get("cameraIp");
            if (v != null) cameraIp = String.valueOf(v).trim();
        }
        return getVehicle(cameraIp);
    }

    @GetMapping("/get_vehicle")
    public Map<String, Object> getVehicleGet(@RequestParam(value = "camera_ip", required = false) String cameraIp) {
        return getVehicle(cameraIp != null ? cameraIp.trim() : null);
    }

    /** Java port of Python java_api.get_vehicle() */
    Map<String, Object> getVehicle(String cameraIp) {
        logger.info("get_vehicle request for camera: {}", cameraIp);

        CameraEventStore.LatestEvent event = eventStore.get(cameraIp);
        if (event == null) {
            logger.info("No event available for camera {}", cameraIp);
            return notDetected(cameraIp);
        }
        if (event.isConsumed()) {
            logger.info("Event already consumed for camera {}", cameraIp);
            return notDetected(cameraIp);
        }

        double age = event.ageSeconds();
        logger.info("Event age: {}s (freshness limit: {}s)", String.format("%.2f", age), props.getFreshnessSeconds());
        if (age > props.getFreshnessSeconds()) {
            logger.info("Event too old for camera {} - not_detected", cameraIp);
            return notDetected(cameraIp);
        }

        PlateInfo info = event.getPlateInfo();
        if (info == null || !info.hasPlate()) {
            logger.info("Event had unreadable plate (noplate) - not_detected");
            return notDetected(cameraIp);
        }

        eventStore.markConsumed(cameraIp);

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("status", "success");
        r.put("camera_ip", cameraIp);
        r.put("Confidence", (int) (info.getConfidenceScore() * 100));
        r.put("PlateNumber", info.getPlateNumber());
        return r;
    }

    private Map<String, Object> notDetected(String cameraIp) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("status", "not_detected");
        r.put("camera_ip", cameraIp);
        r.put("Confidence", null);
        r.put("PlateNumber", null);
        return r;
    }

    @GetMapping("/api/anpr/camera-events/status")
    public Map<String, Object> status() {
        Map<String, Object> r = cameraEventService.stats();
        List<Map<String, Object>> cams = new ArrayList<>();
        for (CameraEventStore.LatestEvent e : eventStore.all()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("cameraIp", e.getCameraIp());
            c.put("plateNumber", e.getPlateInfo() != null ? e.getPlateInfo().getPlateNumber() : null);
            c.put("confidenceScore", e.getPlateInfo() != null ? e.getPlateInfo().getConfidenceScore() : null);
            c.put("detectedTime", e.getDetectedTime());
            c.put("ageSeconds", Math.round(e.ageSeconds() * 10) / 10.0);
            c.put("consumed", e.isConsumed());
            c.put("jsonFile", e.getJsonFile());
            cams.add(c);
        }
        r.put("latestEvents", cams);
        r.put("svg", svgTripService.settings());
        List<SvgTripService.SvgCallResult> svg = svgTripService.recentResults();
        r.put("svgLastResults", svg.size() > 10 ? svg.subList(0, 10) : svg);
        return r;
    }

    @PostMapping("/api/anpr/camera-events/reset")
    public ResponseEntity<Map<String, Object>> reset() {
        cameraEventService.resetDeduplication();
        svgTripService.resetCooldown();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        r.put("message", "De-duplication + SVG cooldown cleared - the same plate can be sent again now");
        return ResponseEntity.ok(r);
    }
}
