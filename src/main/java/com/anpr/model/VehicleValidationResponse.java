package com.anpr.model;

import lombok.Builder;
import lombok.Data;

// ✅ No DB dependency — plain response DTO
@Data
@Builder
public class VehicleValidationResponse {

    // Main result
    private boolean matched;

    // Whether the camera was alive
    private boolean cameraAlive;

    // Plate reported by the ANPR camera
    private String anprPlate;

    // vehicleNo passed to the GET API
    private String registeredVehicleNo;

    // Reason for the true / false result
    private String reason;
}
