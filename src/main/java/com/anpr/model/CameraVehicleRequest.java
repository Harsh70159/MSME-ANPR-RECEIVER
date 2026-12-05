package com.anpr.model;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * Request body for POST /api/anpr/cameras/vehicles
 * (sent by the Python service that reads data from the camera hardware)
 *
 * {
 *   "vehicleNumber":   "PB08GH7788",
 *   "plantCode":       "UCC",
 *   "cameraIp":        "192.168.1.54",
 *   "confidenceScore": 0.97,
 *   "pictureTime":     "2026-09-22T18:30:00",
 *   "plantStage":      "YARD_IN",
 *   "platePicture":    "data:image/jpeg;base64,/9j/4AAQ..."
 * }
 *
 * Python also sends the newer format with "ipAddress" instead of "cameraIp" —
 * both are accepted and bind to the same field.
 */
@Data
public class CameraVehicleRequest {
    private String vehicleNumber;
    private String plantCode;
    @JsonAlias("ipAddress")
    private String cameraIp;
    private Double confidenceScore;
    private String pictureTime;
    private String plantStage;
    private String platePicture;
}
