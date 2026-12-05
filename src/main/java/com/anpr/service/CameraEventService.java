package com.anpr.service;

import com.anpr.config.CameraEventProperties;
import com.anpr.model.PlateInfo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Handles an ANPR push that the camera sends DIRECTLY to this Java server
 * (POST /NotificationInfo/TollgateInfo and friends).
 *
 * Java port of the Python service's tollgate() handler:
 *   1. Parse the camera JSON
 *   2. Work out which camera sent it (camera IP)
 *   3. Read plate / confidence / time
 *   4. De-duplicate per camera:
 *        - exact same snapshot (plate + SnapTime) again        → ignored
 *        - same plate within plate-cooldown-seconds (60s)      → ignored
 *        - unreadable plate within noplate-cooldown-seconds    → ignored
 *   5. Save raw JSON → {json-folder}/{cameraIp}/anpr_event_{ip}_{time}.json
 *   6. Remember it as the camera's latest event (for POST /get_vehicle)
 *   7. Background: save image + vehicle record (CameraEventRecordService)
 *
 * The camera always gets a success ACK — even for duplicates or bad JSON — so it
 * does not keep re-sending the same push.
 */
@Service
public class CameraEventService {

    private static final Logger logger = LoggerFactory.getLogger(CameraEventService.class);

    private static final DateTimeFormatter FILE_TS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSSSSS");
    private static final DateTimeFormatter DETECTED_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** How many plates per camera are remembered before old ones are cleaned up */
    private static final int MAX_SEEN_PER_CAMERA = 100;

    public enum Outcome {
        /** Readable plate — vehicle record will be saved */
        ACCEPTED_PLATE,
        /** Camera could not read the plate — raw JSON/image saved, no vehicle record */
        ACCEPTED_NOPLATE,
        /** Same plate / snapshot seen recently on this camera — ignored */
        DUPLICATE,
        /** Body was empty or not valid JSON — ignored */
        INVALID,
        /** anpr.camera-events.enabled=false */
        DISABLED
    }

    /** Result of one push — returned to the controller (and used by tests) */
    public static class PushResult {
        private final Outcome outcome;
        private final String cameraIp;
        private final PlateInfo plateInfo;
        private final String jsonFile;
        private CameraEventRecordService.DetectionResult detection; // only when waitForResult = true

        PushResult(Outcome outcome, String cameraIp, PlateInfo plateInfo, String jsonFile) {
            this.outcome = outcome;
            this.cameraIp = cameraIp;
            this.plateInfo = plateInfo;
            this.jsonFile = jsonFile;
        }

        public Outcome getOutcome() { return outcome; }
        public String getCameraIp() { return cameraIp; }
        public PlateInfo getPlateInfo() { return plateInfo; }
        public String getJsonFile() { return jsonFile; }
        public CameraEventRecordService.DetectionResult getDetection() { return detection; }
    }

    private final CameraEventProperties props;
    private final CameraPayloadParser parser;
    private final CameraEventStore eventStore;
    private final CameraEventRecordService recordService;

    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectMapper prettyMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    // ── De-duplication state (per camera IP) — guarded by "this" ──
    private final Map<String, Map<String, Long>> seenPlates = new HashMap<>();      // plate → last accepted time (ms)
    private final Map<String, Map<String, String>> seenSnapshots = new HashMap<>(); // plate → last pictureTime
    private final Map<String, Long> lastNoPlateTime = new HashMap<>();             // camera → last noplate time (ms)

    // ── Counters for the status endpoint ──
    private final AtomicLong received   = new AtomicLong();
    private final AtomicLong accepted   = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();
    private final AtomicLong invalid    = new AtomicLong();

    public CameraEventService(CameraEventProperties props,
                              CameraPayloadParser parser,
                              CameraEventStore eventStore,
                              CameraEventRecordService recordService) {
        this.props = props;
        this.parser = parser;
        this.eventStore = eventStore;
        this.recordService = recordService;
    }

    /**
     * @param body               raw request body from the camera
     * @param headerCameraIp     X-Camera-IP header (may be null)
     * @param headerForwardedFor X-Forwarded-For header (may be null)
     * @param remoteAddr         TCP sender address (the camera)
     */
    public PushResult handlePush(byte[] body, String headerCameraIp, String headerForwardedFor, String remoteAddr) {
        return handlePush(body, headerCameraIp, headerForwardedFor, remoteAddr, false);
    }

    /**
     * @param waitForResult false = real camera (ACK at once, rest in the background);
     *                      true  = Postman test (same steps, but waits and returns image / SVG / record result)
     */
    public PushResult handlePush(byte[] body, String headerCameraIp, String headerForwardedFor, String remoteAddr,
                                 boolean waitForResult) {
        received.incrementAndGet();

        if (!props.isEnabled()) {
            return new PushResult(Outcome.DISABLED, null, null, null);
        }

        // ── 1. Parse JSON ──────────────────────────────────────────────
        JsonNode data;
        try {
            String text = new String(body == null ? new byte[0] : body, StandardCharsets.UTF_8).trim();
            if (text.isEmpty() || text.equals("{}")) {
                invalid.incrementAndGet();
                logger.warn("[CAMERA PUSH] Empty body from {} - ignored", remoteAddr);
                return new PushResult(Outcome.INVALID, null, null, null);
            }
            data = mapper.readTree(text);
            if (data == null || !data.isObject()) {
                throw new IllegalArgumentException("body is not a JSON object");
            }
        } catch (Exception e) {
            invalid.incrementAndGet();
            logger.warn("[JSON PARSE ERROR] Invalid request body from camera {}: {}", remoteAddr, e.getMessage());
            return new PushResult(Outcome.INVALID, null, null, null);
        }

        // ── 2. Camera IP ───────────────────────────────────────────────
        String cameraIp = parser.resolveCameraIp(headerCameraIp, headerForwardedFor, remoteAddr,
                data, props.getDefaultCameraIp());

        // ── 3. Plate / confidence / time ───────────────────────────────
        PlateInfo plateInfo = parser.extractPlateInfo(data);

        // ── 4. De-duplicate ────────────────────────────────────────────
        if (isDuplicate(cameraIp, plateInfo)) {
            duplicates.incrementAndGet();
            return new PushResult(Outcome.DUPLICATE, cameraIp, plateInfo, null);
        }
        accepted.incrementAndGet();

        // ── 5. Raw JSON to disk ────────────────────────────────────────
        String safeIp = cameraIp.replace('.', '_').replace(':', '_').replaceAll("[^A-Za-z0-9_-]", "_");
        String fileName = "anpr_event_" + safeIp + "_" + LocalDateTime.now().format(FILE_TS_FMT) + ".json";
        String jsonPath = null;
        if (props.isSaveRawJson()) {
            try {
                Path camDir = Paths.get(props.getJsonFolder(), CameraEventRecordService.safeFolder(cameraIp));
                Files.createDirectories(camDir);
                Path file = camDir.resolve(fileName);
                prettyMapper.writeValue(file.toFile(), data);
                jsonPath = file.toAbsolutePath().toString();
            } catch (Exception e) {
                logger.error("[{}] [STORAGE ERROR] Raw camera JSON not saved: {}", cameraIp, e.getMessage());
            }
        }

        // ── 6. Latest event for /get_vehicle ───────────────────────────
        String detectedTime = snapTimeOrNow(data);
        eventStore.save(cameraIp, plateInfo, detectedTime, jsonPath);

        // ── 7. Image + SVG + vehicle record (background for the camera, inline for Postman) ─
        CameraEventRecordService.DetectionResult detection = null;
        if (waitForResult) {
            detection = recordService.processDetailed(data, plateInfo, fileName, cameraIp);
        } else {
            recordService.processAsync(data, plateInfo, fileName, cameraIp);
        }

        String status = plateInfo.hasPlate()
                ? "Plate: " + plateInfo.getPlateNumber() + " (Conf: " + plateInfo.getConfidenceScore() + ")"
                : "No Plate Detected (noplate)";
        logger.info("[{}] ANPR EVENT RECEIVED: {} | Saved JSON: {}", cameraIp, status, fileName);

        PushResult pr = new PushResult(plateInfo.hasPlate() ? Outcome.ACCEPTED_PLATE : Outcome.ACCEPTED_NOPLATE,
                cameraIp, plateInfo, jsonPath);
        pr.detection = detection;
        return pr;
    }

    /** true = ignore this push. Also records the push when it is NOT a duplicate. */
    private synchronized boolean isDuplicate(String cameraIp, PlateInfo info) {
        long now = nowMillis();
        Map<String, Long> plates = seenPlates.computeIfAbsent(cameraIp, k -> new HashMap<>());
        Map<String, String> snaps = seenSnapshots.computeIfAbsent(cameraIp, k -> new HashMap<>());

        if (info.hasPlate()) {
            String plate = info.getPlateNumber();

            // exact same snapshot re-sent by the camera
            String lastPicTime = snaps.get(plate);
            if (lastPicTime != null && lastPicTime.equals(info.getPictureTime())) {
                logger.info("[{}] [DEDUPLICATION] Same snapshot re-sent for plate '{}' ({}) - ignored",
                        cameraIp, plate, info.getPictureTime());
                return true;
            }

            long lastSeen = plates.getOrDefault(plate, 0L);
            double elapsed = (now - lastSeen) / 1000.0;
            if (elapsed < props.getPlateCooldownSeconds()) {
                logger.info("[{}] [DEDUPLICATION] Suppressed duplicate snapshot for plate '{}' (seen {}s ago, cooldown={}s)",
                        cameraIp, plate, String.format("%.1f", elapsed), props.getPlateCooldownSeconds());
                return true;
            }

            plates.put(plate, now);
            snaps.put(plate, info.getPictureTime());

            // keep memory small
            if (plates.size() > MAX_SEEN_PER_CAMERA) {
                long cutoff = now - props.getPlateCooldownSeconds() * 2000L;
                List<String> toDelete = new ArrayList<>();
                for (Map.Entry<String, Long> e : plates.entrySet()) {
                    if (e.getValue() < cutoff) toDelete.add(e.getKey());
                }
                for (String p : toDelete) {
                    plates.remove(p);
                    snaps.remove(p);
                }
            }
            return false;
        }

        // unreadable plate
        long lastNoPlate = lastNoPlateTime.getOrDefault(cameraIp, 0L);
        if ((now - lastNoPlate) / 1000.0 < props.getNoplateCooldownSeconds()) {
            logger.info("[{}] [DEDUPLICATION] Suppressed repeated unreadable snapshot ('noplate') within {}s window",
                    cameraIp, props.getNoplateCooldownSeconds());
            return true;
        }
        lastNoPlateTime.put(cameraIp, now);
        return false;
    }

    /** Picture.SnapInfo.SnapTime, else server time (yyyy-MM-dd HH:mm:ss) */
    private String snapTimeOrNow(JsonNode data) {
        JsonNode snap = data.path("Picture").path("SnapInfo").path("SnapTime");
        if (snap.isValueNode() && !snap.asText().isEmpty()) return snap.asText();
        return LocalDateTime.now().format(DETECTED_FMT);
    }

    /** Overridable clock (tests) */
    protected long nowMillis() {
        return System.currentTimeMillis();
    }

    /** Counters + settings — shown by GET /api/anpr/camera-events/status */
    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", props.isEnabled());
        m.put("received", received.get());
        m.put("accepted", accepted.get());
        m.put("duplicates", duplicates.get());
        m.put("invalid", invalid.get());
        m.put("jsonFolder", Paths.get(props.getJsonFolder()).toAbsolutePath().toString());
        m.put("imageFolder", Paths.get(props.getImageFolder()).toAbsolutePath().toString());
        m.put("plateCooldownSeconds", props.getPlateCooldownSeconds());
        m.put("noplateCooldownSeconds", props.getNoplateCooldownSeconds());
        m.put("freshnessSeconds", props.getFreshnessSeconds());
        m.put("defaultCameraIp", props.getDefaultCameraIp());
        return m;
    }

    /** Forget one plate (and the noplate timer) of one camera — Postman "force": true */
    public synchronized void forget(String cameraIp, String plate) {
        if (cameraIp == null) return;
        if (plate != null) {
            Map<String, Long> plates = seenPlates.get(cameraIp);
            if (plates != null) plates.remove(plate);
            Map<String, String> snaps = seenSnapshots.get(cameraIp);
            if (snaps != null) snaps.remove(plate);
        }
        lastNoPlateTime.remove(cameraIp);
    }

    /** Forget all de-duplication state (used by tests / the reset endpoint) */
    public synchronized void resetDeduplication() {
        seenPlates.clear();
        seenSnapshots.clear();
        lastNoPlateTime.clear();
    }
}
