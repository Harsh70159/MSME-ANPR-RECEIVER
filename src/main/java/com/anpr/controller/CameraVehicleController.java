package com.anpr.controller;

import com.anpr.model.CameraVehicleRequest;
import com.anpr.service.PlantResolverService;
import com.anpr.service.VehicleRecordStorageService;
import com.anpr.service.VehicleRecordValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manual / external API to save a vehicle record.
 * (The camera itself now pushes directly to /NotificationInfo/TollgateInfo — see
 *  CameraEventService. The Python service is no longer needed. This endpoint is kept
 *  for manual testing and for any other system that wants to post a record.)
 *
 *   POST http://<server>:<port>/api/anpr/cameras/vehicles
 *   Content-Type: application/json
 *
 * Data is saved to the local drive (VehicleRecordStorageService).
 *
 * To view saved data:
 *   GET  http://<server>:<port>/api/anpr/cameras/vehicles
 *        ?date=2026-10-09          (optional, default = today)
 *        &plantCode=UCC            (optional)
 *        &vehicleNumber=PB08GH7788 (optional)
 *        &includeImage=true        (optional, default = false)
 */
@RestController
@RequestMapping("/api/anpr/cameras")
public class CameraVehicleController {

    private static final Logger logger = LoggerFactory.getLogger(CameraVehicleController.class);

    @Autowired
    private VehicleRecordStorageService storageService;

    @Autowired
    private PlantResolverService plantResolverService;

    @Autowired
    private VehicleRecordValidator validator;

    @PostMapping("/vehicles")
    public ResponseEntity<Map<String, Object>> receiveVehicle(@RequestBody CameraVehicleRequest req) {

        logger.info("Vehicle received — vehicle:{} plant:{} cam:{} stage:{} conf:{}",
                req.getVehicleNumber(), req.getPlantCode(), req.getCameraIp(),
                req.getPlantStage(), req.getConfidenceScore());

        //  Fill plantCode / plantStage from the cameraIp mapping or server default if missing
        plantResolverService.fillMissing(req);

        //  Validation
        List<String> errors = validator.validate(req);
        if (!errors.isEmpty()) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("message", "Validation failed");
            body.put("errors", errors);
            return ResponseEntity.badRequest().body(body);
        }

        //  Save to local drive
        try {
            Map<String, Object> saved = storageService.save(req);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("message", "Vehicle data saved");
            body.put("data", saved);
            return ResponseEntity.status(HttpStatus.CREATED).body(body);

        } catch (IllegalArgumentException e) {
            logger.error("Invalid base64 image for {}: {}", req.getVehicleNumber(), e.getMessage());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("message", "platePicture is not a valid base64 image");
            return ResponseEntity.badRequest().body(body);

        } catch (Exception e) {
            logger.error("Save failed for {}: {}", req.getVehicleNumber(), e.getMessage(), e);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("message", "Save failed: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  GET — view saved vehicle records
    // ═══════════════════════════════════════════════════════════════════
    @GetMapping("/vehicles")
    public ResponseEntity<Map<String, Object>> getVehicles(
            @RequestParam(value = "date", required = false) String date,
            @RequestParam(value = "plantCode", required = false) String plantCode,
            @RequestParam(value = "vehicleNumber", required = false) String vehicleNumber,
            @RequestParam(value = "includeImage", defaultValue = "false") boolean includeImage) {

        LocalDate day = null;
        if (!isBlank(date)) {
            try {
                day = LocalDate.parse(date.trim()); // 2026-10-09
            } catch (DateTimeParseException e) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("success", false);
                body.put("message", "Invalid date format — expected yyyy-MM-dd (e.g. 2026-10-09)");
                return ResponseEntity.badRequest().body(body);
            }
        }

        try {
            List<Map<String, Object>> records =
                    storageService.findRecords(day, plantCode, vehicleNumber, includeImage);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("date", (day != null ? day : LocalDate.now()).toString());
            body.put("count", records.size());
            body.put("data", records);
            return ResponseEntity.ok(body);

        } catch (Exception e) {
            logger.error("Records read failed: {}", e.getMessage(), e);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", false);
            body.put("message", "Records read failed: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
        }
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
