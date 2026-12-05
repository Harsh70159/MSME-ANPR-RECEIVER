package com.anpr.service;

import com.anpr.model.CameraVehicleRequest;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Validates + normalises a vehicle record before it is saved.
 * Shared by POST /api/anpr/cameras/vehicles and the direct camera push path,
 * so both paths save records in exactly the same format.
 */
@Component
public class VehicleRecordValidator {

    private static final DateTimeFormatter PICTURE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /**
     * @return list of problems (empty = valid). Also normalises confidenceScore (81 → 0.81)
     *         and pictureTime (always yyyy-MM-ddTHH:mm:ss).
     */
    public List<String> validate(CameraVehicleRequest req) {
        List<String> errors = new ArrayList<>();
        if (isBlank(req.getVehicleNumber())) errors.add("vehicleNumber is required");
        if (isBlank(req.getPlantCode()))     errors.add("plantCode not found — send it in the request, or set anpr.plant.default-code / anpr.plant.cameras in C:/anpr_config/anpr-plant.yml");
        if (isBlank(req.getCameraIp()))      errors.add("cameraIp is required");
        if (isBlank(req.getPlantStage()))    errors.add("plantStage not found — send it in the request, or set anpr.plant.default-stage / anpr.plant.cameras in C:/anpr_config/anpr-plant.yml");

        // confidence must be 0–1; a percentage from the camera (81) is converted to 0.81
        Double conf = req.getConfidenceScore();
        if (conf != null && conf > 1 && conf <= 100) {
            req.setConfidenceScore(conf / 100.0);
            conf = req.getConfidenceScore();
        }
        if (conf != null && (conf < 0 || conf > 1)) {
            errors.add("confidenceScore must be between 0 and 1 (or 0 and 100)");
        }

        // pictureTime: both "2026-09-22T18:30:00" and the camera style "2026-09-22 18:30:00" are accepted
        if (!isBlank(req.getPictureTime())) {
            LocalDateTime t = parsePictureTime(req.getPictureTime().trim());
            if (t == null) {
                errors.add("Invalid pictureTime format — expected yyyy-MM-ddTHH:mm:ss or yyyy-MM-dd HH:mm:ss");
            } else {
                req.setPictureTime(t.format(PICTURE_TIME_FMT)); // always stored in one format
            }
        }
        return errors;
    }

    /** Accepts ISO (with T, optional milliseconds), space-separated, or with a zone offset (+05:30 / Z) */
    private LocalDateTime parsePictureTime(String v) {
        try {
            return LocalDateTime.parse(v.replace(' ', 'T'));
        } catch (DateTimeParseException ignored) { }
        try {
            return OffsetDateTime.parse(v.replace(' ', 'T'))
                    .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException ignored) { }
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
