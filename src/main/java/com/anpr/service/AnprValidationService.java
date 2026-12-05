package com.anpr.service;

import com.anpr.model.DetectionPayload;
import com.anpr.model.VehicleValidationResponse;
import com.anpr.websocket.AnprWebSocketHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class AnprValidationService {

    private static final Logger logger = LoggerFactory.getLogger(AnprValidationService.class);

    @Value("${anpr.default-camera:Gate Out Cam - 1}")
    private String defaultCamera;

    @Value("${anpr.validation.wait.seconds:60}")
    private int waitSeconds;

    @Autowired
    private AnprWebSocketHandler webSocketHandler;

    @Autowired
    private ImageSaveService imageSaveService;

    public VehicleValidationResponse validate(String registeredVehicleNo) {

        // ═══════════════════════════════════════════════════════
        // STEP 1: Camera alive check
        // KeepAlive is pushed by the camera — check when it was last received
        // No need to call the camera directly
        // ═══════════════════════════════════════════════════════
        logger.info("STEP 1 — Camera alive check (KeepAlive received from server?)");

        if (!webSocketHandler.isCameraAlive()) {
            logger.error("STEP 1 FAILED — No KeepAlive received from camera yet");
            return VehicleValidationResponse.builder()
                    .matched(false)
                    .cameraAlive(false)
                    .registeredVehicleNo(registeredVehicleNo)
                    .anprPlate(null)
                    .reason("No KeepAlive received from the camera. " +
                            "Check the camera's Platform Server settings (server IP / port 8099).")
                    .build();
        }
        logger.info("STEP 1 PASSED — Camera alive (KeepAlive received)");

        // ═══════════════════════════════════════════════════════
        // STEP 2: Old detection clear
        // ═══════════════════════════════════════════════════════
        webSocketHandler.clearLatest(defaultCamera);
        logger.info("STEP 2 — Old data cleared");

        // ═══════════════════════════════════════════════════════
        // STEP 3: Wait for the camera's TollgateInfo push
        // Camera: 192.168.1.250 → POST http://192.168.1.31:8099/NotificationInfo/TollgateInfo
        // Vehicle in front of camera → camera detects → camera pushes
        // ═══════════════════════════════════════════════════════
        logger.info("STEP 3 — Waiting {}s for the vehicle to be detected...", waitSeconds);

        DetectionPayload detection = waitForFreshDetection(waitSeconds);

        if (detection == null) {
            return VehicleValidationResponse.builder()
                    .matched(false)
                    .cameraAlive(true)
                    .registeredVehicleNo(registeredVehicleNo)
                    .anprPlate(null)
                    .reason("Camera did not detect any vehicle within " + waitSeconds + "s. " +
                            "Bring the vehicle in front of the camera.")
                    .build();
        }

        String anprPlate = detection.getPlateNumber();
        logger.info("STEP 3 PASSED — Plate: [{}]", anprPlate);

        // ═══════════════════════════════════════════════════════
        // STEP 4: Images save
        // ═══════════════════════════════════════════════════════
        Map<String, String> images = detection.getImages();
        if (images != null) {
            if (images.get("vehicleImage") != null)
                imageSaveService.saveImage(images.get("vehicleImage"), anprPlate, "vehicle");
            if (images.get("numberPlate") != null)
                imageSaveService.saveImage(images.get("numberPlate"), anprPlate, "plate");
            if (images.get("wideView") != null)
                imageSaveService.saveImage(images.get("wideView"), anprPlate, "wide");
        }
        logger.info("STEP 4 DONE — Images saved");

        // ═══════════════════════════════════════════════════════
        // STEP 5: Compare ANPR plate vs registered vehicleNo
        // ═══════════════════════════════════════════════════════
        // Compare ignoring spaces / dashes / dots — "RJ14 AB-1234" == "RJ14AB1234"
        String normalizedAnpr       = anprPlate.toUpperCase().replaceAll("[^A-Z0-9]", "");
        String normalizedRegistered = registeredVehicleNo.toUpperCase().replaceAll("[^A-Z0-9]", "");

        logger.info("STEP 5 — ANPR:[{}] vs Registered:[{}]",
                normalizedAnpr, normalizedRegistered);

        boolean matched = normalizedAnpr.equals(normalizedRegistered);

        if (!matched) {
            return VehicleValidationResponse.builder()
                    .matched(false)
                    .cameraAlive(true)
                    .anprPlate(normalizedAnpr)
                    .registeredVehicleNo(normalizedRegistered)
                    .reason("ANPR [" + normalizedAnpr + "] != Registered ["
                            + normalizedRegistered + "]")
                    .build();
        }

        logger.info("STEP 5 PASSED — MATCH! [{}]", normalizedAnpr);

        return VehicleValidationResponse.builder()
                .matched(true)
                .cameraAlive(true)
                .anprPlate(normalizedAnpr)
                .registeredVehicleNo(normalizedRegistered)
                .reason("Vehicle successfully validated")
                .build();
    }

    private DetectionPayload waitForFreshDetection(int timeoutSeconds) {
        long startTime = System.currentTimeMillis();
        long timeoutMs = timeoutSeconds * 1000L;
        int  checks    = 0;

        while (System.currentTimeMillis() - startTime < timeoutMs) {
            checks++;
            try {
                Object latest = webSocketHandler.getLatest(defaultCamera);
                if (latest instanceof DetectionPayload) {
                    DetectionPayload payload = (DetectionPayload) latest;
                    String plate = payload.getPlateNumber();
                    if (plate != null && !plate.trim().isEmpty()
                            && !plate.equalsIgnoreCase("UNKNOWN")) {
                        logger.info("Detection after {}ms: [{}]",
                                System.currentTimeMillis() - startTime, plate);
                        return payload;
                    }
                }
                TimeUnit.MILLISECONDS.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                logger.error("Wait error: {}", e.getMessage());
            }
        }
        logger.warn("Timeout {}s (checks: {})", timeoutSeconds, checks);
        return null;
    }
}
