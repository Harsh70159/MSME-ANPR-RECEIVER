package com.anpr.service;

import com.anpr.model.DetectionPayload;
import com.anpr.websocket.AnprWebSocketHandler;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * CP Plus Camera exact payload processor
 *
 * Plate    → Picture.Plate.PlateNumber
 * Images   → Picture.NormalPic / CutoutPic / VehiclePic
 * DeviceID → Picture.SnapInfo.DeviceID
 * Conf     → Picture.Plate.Confidence
 */
@Service
public class PlateEventProcessor {

    private static final Logger logger = LoggerFactory.getLogger(PlateEventProcessor.class);

    @Value("${anpr.payload-save-path:last_payload.json}")
    private String payloadSavePath;

    @Autowired
    private PlateParserService plateParserService;

    @Autowired
    private CameraResolverService cameraResolverService;

    @Autowired
    private AnprWebSocketHandler webSocketHandler;

    @Async
    public void processPlateEvent(byte[] rawBytes) {
        String rawStr = new String(rawBytes);

        // ✅ Ignore empty pushes (KeepAlive style)
        if (rawStr.trim().isEmpty() || rawStr.trim().equals("{}")) {
            logger.warn("Empty TollgateInfo received — skipping");
            return;
        }

        logger.info("Processing TollgateInfo payload ({} bytes)", rawBytes.length);

        // ✅ Plate extract — Picture.Plate.PlateNumber
        String plate = plateParserService.extractPlate(rawStr);
        logger.info("Plate extracted: [{}]", plate);

        if (plate.equals("UNKNOWN")) {
            logger.warn("Plate not found in payload — raw: {}",
                    rawStr.length() > 300 ? rawStr.substring(0, 300) + "..." : rawStr);
        }

        // ✅ Meta extract — confidence, deviceId, timestamp
        Map<String, String> meta = plateParserService.extractMeta(rawStr);

        // ✅ DeviceID → Camera label
        JsonNode root = plateParserService.parseJson(rawStr);
        String deviceId = root.path("Picture").path("SnapInfo")
                              .path("DeviceID").asText("");
        if (deviceId.isEmpty()) {
            deviceId = meta.getOrDefault("device_id", "");
        }
        String cameraLabel = cameraResolverService.resolveCamera(deviceId, "1");

        // ✅ Confidence
        Integer confidence = null;
        String confStr = meta.get("confidence");
        if (confStr != null) {
            try { confidence = Integer.parseInt(confStr); }
            catch (NumberFormatException ignored) {}
        }

        System.out.printf("PLATE: %s | Camera: %s | Conf: %s%n",
                plate, cameraLabel, confidence != null ? confidence + "%" : "N/A");

        // ✅ Images extract — NormalPic / CutoutPic / VehiclePic
        Map<String, String> images = plateParserService.extractImages(rawStr);
        logger.info("Images extracted — vehicle:{} plate:{} wide:{}",
                images.get("vehicleImage") != null ? "YES" : "NO",
                images.get("numberPlate")  != null ? "YES" : "NO",
                images.get("wideView")     != null ? "YES" : "NO");

        // ✅ SnapTime as timestamp
        String timestamp = meta.getOrDefault("timestamp",
                LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));

        // ✅ Build DetectionPayload — No DB
        DetectionPayload event = DetectionPayload.builder()
                .plateNumber(plate)
                .images(images)
                .cameraLabel(cameraLabel)
                .confidence(confidence)
                .timestamp(timestamp)
                .build();

        // ✅ Save raw payload to disk
        try {
            Files.write(Paths.get(payloadSavePath), rawStr.getBytes());
        } catch (IOException e) {
            logger.warn("Could not save payload: {}", e.getMessage());
        }

        // ✅ WebSocket broadcast + update latest
        webSocketHandler.updateLatest(cameraLabel, event);
        webSocketHandler.broadcast(event);

        System.out.printf("BROADCAST SUCCESS: %s%n", plate);
    }
}