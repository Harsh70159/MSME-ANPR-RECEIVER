package com.anpr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CP Plus Camera exact payload format:
 * {
 *   "Picture": {
 *     "Plate": {
 *       "PlateNumber": "KA22A5084",
 *       "Confidence": 81
 *     },
 *     "SnapInfo": {
 *       "DeviceID": "5fa6ad58-...",
 *       "SnapTime": "2026-04-15 17:39:28"
 *     },
 *     "NormalPic":  { "Content": "base64..." },
 *     "CutoutPic":  { "Content": "base64..." },
 *     "VehiclePic": { "Content": "base64..." },
 *     "Vehicle": {
 *       "VehicleType": "MidTruck",
 *       "VehicleColor": "Darkorange"
 *     }
 *   }
 * }
 */
@Service
public class PlateParserService {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * ✅ Extract plate from CP Plus exact format
     * Picture.Plate.PlateNumber
     */
    public String extractPlate(String rawResponse) {
        try {
            JsonNode root = objectMapper.readTree(rawResponse);

            // ✅ CP Plus format: Picture.Plate.PlateNumber
            JsonNode plateNumber = root.path("Picture")
                                       .path("Plate")
                                       .path("PlateNumber");

            if (!plateNumber.isMissingNode() && !plateNumber.isNull()) {
                String plate = plateNumber.asText().trim().toUpperCase();
                if (!plate.isEmpty()) {
                    return plate;
                }
            }

            // Fallback 1 — direct PlateNumber field
            JsonNode direct = root.path("PlateNumber");
            if (!direct.isMissingNode() && !direct.isNull()) {
                String plate = direct.asText().trim().toUpperCase();
                if (!plate.isEmpty()) return plate;
            }

            // Fallback 2 — regex patterns
            return extractPlateByRegex(rawResponse);

        } catch (Exception e) {
            return extractPlateByRegex(rawResponse);
        }
    }

    /**
     * ✅ Extract meta — Confidence, DeviceID, SnapTime, VehicleType
     */
    public Map<String, String> extractMeta(String rawResponse) {
        Map<String, String> meta = new HashMap<>();
        try {
            JsonNode root = objectMapper.readTree(rawResponse);
            JsonNode picture = root.path("Picture");

            // Confidence → Picture.Plate.Confidence
            JsonNode conf = picture.path("Plate").path("Confidence");
            if (!conf.isMissingNode()) meta.put("confidence", conf.asText());

            // DeviceID → Picture.SnapInfo.DeviceID
            JsonNode deviceId = picture.path("SnapInfo").path("DeviceID");
            if (!deviceId.isMissingNode()) meta.put("device_id", deviceId.asText());

            // SnapTime → Picture.SnapInfo.SnapTime
            JsonNode snapTime = picture.path("SnapInfo").path("SnapTime");
            if (!snapTime.isMissingNode()) meta.put("timestamp", snapTime.asText());

            // VehicleType → Picture.Vehicle.VehicleType
            JsonNode vehicleType = picture.path("Vehicle").path("VehicleType");
            if (!vehicleType.isMissingNode()) meta.put("vehicle_type", vehicleType.asText());

            // Direction → Picture.SnapInfo.Direction
            JsonNode direction = picture.path("SnapInfo").path("Direction");
            if (!direction.isMissingNode()) meta.put("direction", direction.asText());

        } catch (Exception e) {
            // fallback — regex
            extractMetaByRegex(rawResponse, meta);
        }
        return meta;
    }

    /**
     * ✅ Extract images from CP Plus exact format
     * Picture.NormalPic.Content  → vehicleImage
     * Picture.CutoutPic.Content  → numberPlate (plate cutout)
     * Picture.VehiclePic.Content → wideView
     */
    public Map<String, String> extractImages(String rawResponse) {
        Map<String, String> images = new HashMap<>();
        images.put("vehicleImage", null);
        images.put("numberPlate",  null);
        images.put("wideView",     null);

        try {
            JsonNode root    = objectMapper.readTree(rawResponse);
            JsonNode picture = root.path("Picture");

            // NormalPic → vehicleImage
            JsonNode normalPic = picture.path("NormalPic").path("Content");
            if (!normalPic.isMissingNode() && !normalPic.isNull())
                images.put("vehicleImage", normalPic.asText());

            // CutoutPic → numberPlate (plate close-up)
            JsonNode cutoutPic = picture.path("CutoutPic").path("Content");
            if (!cutoutPic.isMissingNode() && !cutoutPic.isNull())
                images.put("numberPlate", cutoutPic.asText());

            // VehiclePic → wideView
            JsonNode vehiclePic = picture.path("VehiclePic").path("Content");
            if (!vehiclePic.isMissingNode() && !vehiclePic.isNull())
                images.put("wideView", vehiclePic.asText());

            // ✅ Add data:image prefix for React rendering
            images.replaceAll((key, val) -> {
                if (val != null && !val.isEmpty() && !val.startsWith("data:"))
                    return "data:image/jpeg;base64," + val;
                return val;
            });

        } catch (Exception e) {
            // return empty images
        }
        return images;
    }

    /**
     * Parse JSON safely
     */
    public JsonNode parseJson(String raw) {
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    // ── Regex fallbacks ──────────────────────────────────────

    private String extractPlateByRegex(String raw) {
        String[] patterns = {
            "\"PlateNumber\"\\s*:\\s*\"([^\"]+)\"",
            "\"PlateNo\"\\s*:\\s*\"([^\"]+)\"",
            "\"LicensePlate\"\\s*:\\s*\"([^\"]+)\"",
            "\"plate\"\\s*:\\s*\"([^\"]+)\""
        };
        for (String pat : patterns) {
            Matcher m = Pattern.compile(pat, Pattern.CASE_INSENSITIVE).matcher(raw);
            if (m.find()) {
                String candidate = m.group(1).trim().toUpperCase();
                if (candidate.replaceAll("[^A-Z0-9]", "").length() >= 4)
                    return candidate;
            }
        }
        return "UNKNOWN";
    }

    private void extractMetaByRegex(String raw, Map<String, String> meta) {
        Map<String, String> patterns = new HashMap<>();
        patterns.put("confidence", "\"(?:Accuracy|Confidence)\"\\s*:\\s*(\\d+)");
        patterns.put("device_id",  "\"(?:DeviceID|DeviceId|deviceId)\"\\s*:\\s*\"([^\"]+)\"");
        patterns.put("timestamp",  "\"(?:SnapTime|TimeStamp|timestamp)\"\\s*:\\s*\"([^\"]+)\"");

        patterns.forEach((key, pat) -> {
            Matcher m = Pattern.compile(pat, Pattern.CASE_INSENSITIVE).matcher(raw);
            if (m.find()) meta.put(key, m.group(1).trim());
        });
    }
}
