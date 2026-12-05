package com.anpr.controller;

import com.anpr.model.VehicleValidationResponse;
import com.anpr.service.AnprValidationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

// ✅ No DB dependency
@RestController
@RequestMapping("/api/anpr")
public class VehiclePlantValidationController {

    private static final Logger logger =
            LoggerFactory.getLogger(VehiclePlantValidationController.class);

    @Autowired
    private AnprValidationService anprValidationService;

    /**
     * GET /api/anpr/validate?vehicleNo=RJ14AB1234
     *
     * STEP 1 → POST camera/NotificationInfo/KeepAlive  → alive?
     * STEP 2 → POST camera/NotificationInfo/TollgateInfo → plate + image
     * STEP 3 → Image save
     * STEP 4 → ANPR plate == vehicleNo → true/false
     */
    @GetMapping("/validate")
    public ResponseEntity<Map<String, Object>> validateVehicle(
            @RequestParam("vehicleNo") String vehicleNo) {

        logger.info("Validation request — vehicleNo: {}", vehicleNo);
        Map<String, Object> response = new HashMap<>();

        if (vehicleNo == null || vehicleNo.trim().isEmpty()) {
            response.put("matched",     false);
            response.put("cameraAlive", false);
            response.put("reason",      "vehicleNo parameter is required");
            return ResponseEntity.badRequest().body(response);
        }

        try {
            VehicleValidationResponse result =
                    anprValidationService.validate(vehicleNo.trim().toUpperCase());

            response.put("matched",             result.isMatched());
            response.put("cameraAlive",         result.isCameraAlive());
            response.put("anprPlate",           result.getAnprPlate());
            response.put("registeredVehicleNo", result.getRegisteredVehicleNo());
            response.put("reason",              result.getReason());

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            logger.error("Validation error: {}", e.getMessage());
            response.put("matched",     false);
            response.put("cameraAlive", false);
            response.put("reason",      "Server error: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }
}
