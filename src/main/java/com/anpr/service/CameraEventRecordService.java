package com.anpr.service;

import com.anpr.config.CameraEventProperties;
import com.anpr.model.CameraVehicleRequest;
import com.anpr.model.PlateInfo;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Background step after a camera push was accepted.
 * Java port of the Python service's process_and_send_event():
 *
 *   1. Decode the camera image → event_images/{cameraIp}/anpr_event_....jpg
 *   2. No readable plate → stop here (no "UNKNOWN" records are saved)
 *   3. Build the vehicle record (vehicleNumber, cameraIp, confidenceScore, pictureTime, platePicture)
 *   4. Send vehicleNumber + imageBase64 + camera IP to SVG /api/anpr/vehicle-event (SvgTripService)
 *      → SVG finds the camera in deviceMaster and runs the normal stage flow (Yard-In = trip creation)
 *      and answers with plantCode + stage
 *   5. plantCode / plantStage = SVG answer (deviceMaster), else last known for the camera, else anpr-plant.yml
 *   6. Save it with VehicleRecordStorageService → records.jsonl (+ image) → central sync
 *
 * Before, step 5 was an HTTP POST from Python to /api/anpr/cameras/vehicles.
 * Now it is a direct method call — no Python, no HTTP hop, no retries needed.
 */
@Service
public class CameraEventRecordService {

    private static final Logger logger = LoggerFactory.getLogger(CameraEventRecordService.class);

    private final CameraEventProperties props;
    private final CameraPayloadParser parser;
    private final PlantResolverService plantResolverService;
    private final VehicleRecordValidator validator;
    private final VehicleRecordStorageService storageService;
    private final SvgTripService svgTripService;

    public CameraEventRecordService(CameraEventProperties props,
                                    CameraPayloadParser parser,
                                    PlantResolverService plantResolverService,
                                    VehicleRecordValidator validator,
                                    VehicleRecordStorageService storageService,
                                    SvgTripService svgTripService) {
        this.props = props;
        this.parser = parser;
        this.plantResolverService = plantResolverService;
        this.validator = validator;
        this.storageService = storageService;
        this.svgTripService = svgTripService;
    }

    /** Runs on a background thread so the camera gets its ACK immediately. */
    @Async
    public void processAsync(JsonNode data, PlateInfo plateInfo, String jsonFileName, String cameraIp) {
        process(data, plateInfo, jsonFileName, cameraIp);
    }

    /**
     * @return the saved vehicle record, or null when nothing was saved (noplate / invalid / error)
     */
    public Map<String, Object> process(JsonNode data, PlateInfo plateInfo, String jsonFileName, String cameraIp) {
        return processDetailed(data, plateInfo, jsonFileName, cameraIp).getSavedRecord();
    }

    /**
     * The ONE processing path for every camera event — real camera push and Postman test alike:
     *   image from the camera JSON → event_images → (readable plate) SVG → local record → central sync
     */
    public DetectionResult processDetailed(JsonNode data, PlateInfo plateInfo, String jsonFileName, String cameraIp) {
        DetectionResult result = new DetectionResult();
        try {
            // ── 1. Image ────────────────────────────────────────────────
            String cleanBase64 = null;
            String picData = parser.extractPictureBase64(data);
            if (picData != null) {
                try {
                    String b64 = normaliseBase64(picData);
                    byte[] imageBytes = Base64.getMimeDecoder().decode(b64);
                    if (!looksLikeImage(imageBytes)) {
                        throw new IllegalArgumentException("decoded data is not a JPEG/PNG/BMP image ("
                                + imageBytes.length + " bytes)");
                    }
                    cleanBase64 = b64;
                    result.imageBytes = imageBytes.length;

                    if (props.isSaveEventImage()) {
                        Path camDir = Paths.get(props.getImageFolder(), safeFolder(cameraIp));
                        Files.createDirectories(camDir);
                        Path imagePath = camDir.resolve(jsonFileName.replace(".json", ".jpg"));
                        Files.write(imagePath, imageBytes);
                        result.eventImagePath = imagePath.toAbsolutePath().toString();
                        logger.info("[{}] [STORAGE] Image saved: {}", cameraIp, result.eventImagePath);
                    }
                } catch (Exception e) {
                    result.imageError = e.getMessage();
                    logger.error("[{}] [STORAGE ERROR] Camera image could not be decoded/saved: {}", cameraIp, e.getMessage());
                    cleanBase64 = null; // record is still saved, without image
                }
            } else {
                result.imageError = "no image in camera payload";
                logger.info("[{}] [STORAGE] No image in camera payload {}", cameraIp, jsonFileName);
            }

            // ── 2. No readable plate → do not create a record ─────────────
            if (!plateInfo.hasPlate()) {
                logger.info("[{}] [ANPR NOTICE] Snapshot {} recorded, but the camera could not read the plate ('noplate'). "
                        + "No vehicle record is saved.", cameraIp, jsonFileName);
                result.recordError = "camera could not read the plate (noplate) - nothing sent to SVG";
                return result;
            }

            return handleDetection(result, plateInfo, cameraIp, cleanBase64);

        } catch (Exception e) {
            logger.error("[{}] [RECORD ERROR] Unexpected error while saving camera event {}: {}",
                    cameraIp, jsonFileName, e.getMessage(), e);
            result.recordError = e.getMessage();
            return result;
        }
    }

    /**
     * Readable plate → SVG first (deviceMaster gives plant + stage, Yard-In creates the trip)
     * → local record with that plant/stage → records.jsonl → CentralSyncService.
     */
    private DetectionResult handleDetection(DetectionResult result, PlateInfo plateInfo, String cameraIp, String cleanBase64) {

        // ── 3. Build the record ───────────────────────────────────────────
        CameraVehicleRequest req = new CameraVehicleRequest();
        req.setVehicleNumber(plateInfo.getPlateNumber());
        req.setCameraIp(cameraIp);
        req.setConfidenceScore(plateInfo.getConfidenceScore());
        req.setPictureTime(plateInfo.getPictureTime());
        req.setPlatePicture(cleanBase64 != null ? "data:image/jpeg;base64," + cleanBase64 : null);

        // ── 4. SVG: camera IP → deviceMaster → stage → Yard-In (trip) ─────
        try {
            result.svg = svgTripService.forwardDetection(req, cleanBase64);
        } catch (Exception e) {
            logger.error("[{}] [SVG] Forwarding failed for {}: {}", cameraIp, req.getVehicleNumber(), e.getMessage(), e);
        }

        // ── 5. plant / stage: SVG answer (deviceMaster) → last known for camera → anpr-plant.yml ─
        String[] known = null;
        if (result.svg != null && notBlank(result.svg.getPlantCode())) {
            known = new String[]{result.svg.getPlantCode(), result.svg.getStage()};
            cameraPlant.put(cameraIp, known);
        } else {
            known = cameraPlant.get(cameraIp);
        }
        if (known != null) {
            req.setPlantCode(known[0]);
            if (notBlank(known[1])) req.setPlantStage(known[1]);
        }
        plantResolverService.fillMissing(req);

        List<String> errors = validator.validate(req);

        // ── 6. Save → records.jsonl (CentralSyncService pushes it to central) ─
        if (!errors.isEmpty()) {
            logger.warn("[{}] [RECORD] Local record for {} not saved - plant/stage unknown ({}). "
                    + "SVG answer had no plantCode (camera not in deviceMaster / SVG not reachable).",
                    cameraIp, req.getVehicleNumber(), errors);
            result.recordError = errors.toString();
            return result;
        }
        try {
            result.savedRecord = storageService.save(req);
            logger.info("[{}] [RECORD SAVED] vehicle={} plant={} stage={} conf={} time={} image={} json={} -> central sync",
                    cameraIp, req.getVehicleNumber(), req.getPlantCode(), req.getPlantStage(),
                    req.getConfidenceScore(), req.getPictureTime(),
                    result.savedRecord.get("platePicturePath"), result.savedRecord.get("jsonPath"));
        } catch (Exception e) {
            result.recordError = e.getMessage();
            logger.error("[{}] [RECORD ERROR] Local save failed for {}: {}", cameraIp, req.getVehicleNumber(), e.getMessage(), e);
        }
        return result;
    }

    /** camera IP → {plantCode, stage} learned from SVG answers */
    private final java.util.concurrent.ConcurrentHashMap<String, String[]> cameraPlant = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** What happened to one camera event: image, SVG answer, local record */
    public static class DetectionResult {
        private String eventImagePath;
        private Integer imageBytes;
        private String imageError;
        private SvgTripService.SvgCallResult svg;
        private Map<String, Object> savedRecord;
        private String recordError;

        public String getEventImagePath() { return eventImagePath; }
        public Integer getImageBytes() { return imageBytes; }
        public String getImageError() { return imageError; }
        public SvgTripService.SvgCallResult getSvg() { return svg; }
        public Map<String, Object> getSavedRecord() { return savedRecord; }
        public String getRecordError() { return recordError; }
    }

    /** Strips a data-url prefix + whitespace and adds missing '=' padding (Python did the same padding). */
    static String normaliseBase64(String value) {
        String v = value.trim();
        if (v.startsWith("data:") && v.contains(",")) {
            v = v.substring(v.indexOf(',') + 1);
        }
        v = v.replaceAll("[^A-Za-z0-9+/=]", "");
        v = v.replaceAll("=+$", "");
        int pad = (4 - v.length() % 4) % 4;
        if (pad == 3) throw new IllegalArgumentException("invalid base64 length");
        StringBuilder sb = new StringBuilder(v);
        for (int i = 0; i < pad; i++) sb.append('=');
        return sb.toString();
    }

    /** JPEG (FF D8 FF), PNG (89 50 4E 47), BMP ("BM"), GIF ("GIF8") */
    static boolean looksLikeImage(byte[] b) {
        if (b == null || b.length < 16) return false;
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return true;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if (b[0] == 'B' && b[1] == 'M') return true;
        return b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8';
    }

    /** Camera IP → safe folder name ("192.168.1.54" stays, ':' and anything odd → '_') */
    static String safeFolder(String cameraIp) {
        String s = (cameraIp == null ? "unknown_camera" : cameraIp).replaceAll("[^A-Za-z0-9._-]", "_");
        s = s.replace("..", "_");
        return s.isEmpty() ? "unknown_camera" : s;
    }
}
