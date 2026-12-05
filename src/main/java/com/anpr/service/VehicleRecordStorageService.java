package com.anpr.service;

import com.anpr.model.CameraVehicleRequest;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.DirectoryStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Saves camera vehicle records to the LOCAL DRIVE.
 *
 * Folder structure:
 *   {base-path}/{plantCode}/{yyyy-MM-dd}/
 *       PB08GH7788_YARD_IN_20260922_183000_123.jpg   ← image (decoded from base64)
 *       PB08GH7788_YARD_IN_20260922_183000_123.json  ← all other fields + image path
 *       records.jsonl                                ← all records of the day (1 line = 1 record)
 */
@Service
public class VehicleRecordStorageService {

    private static final Logger logger = LoggerFactory.getLogger(VehicleRecordStorageService.class);

    private static final DateTimeFormatter DAY_FMT  = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    @Value("${anpr.vehicle-records.path:C:/anpr_vehicle_records/}")
    private String basePath;

    private final ObjectMapper prettyMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private final ObjectMapper lineMapper   = new ObjectMapper();

    /**
     * @return the saved record (without base64) — returned in the response
     */
    public synchronized Map<String, Object> save(CameraVehicleRequest req) throws IOException {
        LocalDateTime now = LocalDateTime.now();

        String vehicle = safe(req.getVehicleNumber().trim().toUpperCase());
        String plant   = safe(req.getPlantCode().trim().toUpperCase());
        String stage   = req.getPlantStage() != null ? safe(req.getPlantStage().trim().toUpperCase()) : "NA";

        //  Folder: base/UCC/2026-10-07/
        Path dir = Paths.get(basePath, plant, now.format(DAY_FMT));
        Files.createDirectories(dir);

        String baseName = vehicle + "_" + stage + "_" + now.format(FILE_FMT);

        //  Save image (if provided)
        String imagePath = null;
        if (req.getPlatePicture() != null && !req.getPlatePicture().trim().isEmpty()) {
            String[] parsed = splitDataUrl(req.getPlatePicture().trim());
            byte[] imageBytes = Base64.getDecoder().decode(parsed[1].replaceAll("\\s", "")); // throws IllegalArgumentException if invalid
            Path imgFile = dir.resolve(baseName + "." + parsed[0]);
            Files.write(imgFile, imageBytes);
            imagePath = imgFile.toAbsolutePath().toString();
            logger.info("Image saved: {} ({} bytes)", imagePath, imageBytes.length);
        }

        //  Record JSON (file path instead of base64)
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("recordId",        UUID.randomUUID().toString());
        record.put("vehicleNumber",   req.getVehicleNumber().trim().toUpperCase());
        record.put("plantCode",       req.getPlantCode().trim().toUpperCase());
        record.put("cameraIp",        req.getCameraIp());
        record.put("confidenceScore", req.getConfidenceScore());
        record.put("pictureTime",     req.getPictureTime());
        record.put("plantStage",      req.getPlantStage());
        record.put("platePicturePath", imagePath);
        record.put("receivedAt",      now.toString());

        Path jsonFile = dir.resolve(baseName + ".json");
        prettyMapper.writeValue(jsonFile.toFile(), record);
        record.put("jsonPath", jsonFile.toAbsolutePath().toString());

        //  Daily log — one line per record (easy to use for reports later)
        Files.write(dir.resolve("records.jsonl"),
                (lineMapper.writeValueAsString(record) + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        logger.info("Vehicle record saved: {} | {} | {}", vehicle, plant, jsonFile.toAbsolutePath());
        return record;
    }

    // ═══════════════════════════════════════════════════════════════════
    //  GET — read saved records back
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Returns the saved records of one day (from records.jsonl).
     *
     * @param date          yyyy-MM-dd (null = today)
     * @param plantCode     null = all plants
     * @param vehicleNumber null = all vehicles
     * @param includeImage  true = also return platePicture as base64
     */
    public List<Map<String, Object>> findRecords(LocalDate date, String plantCode,
                                                 String vehicleNumber, boolean includeImage) throws IOException {
        String day = (date != null ? date : LocalDate.now()).format(DAY_FMT);
        List<Map<String, Object>> result = new ArrayList<>();

        Path base = Paths.get(basePath);
        if (!Files.isDirectory(base)) {
            return result; // nothing saved yet
        }

        // Which plant folders to read
        List<Path> plantDirs = new ArrayList<>();
        if (plantCode != null && !plantCode.trim().isEmpty()) {
            plantDirs.add(base.resolve(safe(plantCode.trim().toUpperCase())));
        } else {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(base)) {
                for (Path p : ds) {
                    if (Files.isDirectory(p)) plantDirs.add(p);
                }
            }
        }

        String vehicleFilter = (vehicleNumber != null && !vehicleNumber.trim().isEmpty())
                ? vehicleNumber.trim().toUpperCase() : null;

        for (Path plantDir : plantDirs) {
            Path log = plantDir.resolve(day).resolve("records.jsonl");
            if (!Files.exists(log)) continue;

            for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) continue;
                Map<String, Object> rec;
                try {
                    rec = lineMapper.readValue(line, new TypeReference<LinkedHashMap<String, Object>>() {});
                } catch (Exception e) {
                    logger.warn("Bad line skipped in {}: {}", log, e.getMessage());
                    continue;
                }

                if (vehicleFilter != null && !vehicleFilter.equals(String.valueOf(rec.get("vehicleNumber")))) {
                    continue;
                }

                if (includeImage) {
                    rec.put("platePicture", readImageAsDataUrl((String) rec.get("platePicturePath")));
                }
                result.add(rec);
            }
        }
        return result;
    }

    /** Saved image file → "data:image/jpeg;base64,...." (null if the file is missing) */
    private String readImageAsDataUrl(String imagePath) {
        if (imagePath == null) return null;
        try {
            Path img = Paths.get(imagePath);
            if (!Files.exists(img)) return null;
            String name = img.getFileName().toString().toLowerCase();
            String mime = name.endsWith(".png")  ? "image/png"
                        : name.endsWith(".bmp")  ? "image/bmp"
                        : name.endsWith(".webp") ? "image/webp"
                        : "image/jpeg";
            return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(img));
        } catch (Exception e) {
            logger.warn("Image read failed {}: {}", imagePath, e.getMessage());
            return null;
        }
    }

    /** "data:image/png;base64,xxxx" → ["png", "xxxx"];  plain "xxxx" → ["jpg", "xxxx"] */
    private String[] splitDataUrl(String value) {
        String ext = "jpg";
        String data = value;
        if (value.startsWith("data:") && value.contains(",")) {
            String header = value.substring(5, value.indexOf(',')).toLowerCase(); // image/jpeg;base64
            data = value.substring(value.indexOf(',') + 1);
            if (header.startsWith("image/png"))       ext = "png";
            else if (header.startsWith("image/bmp"))  ext = "bmp";
            else if (header.startsWith("image/webp")) ext = "webp";
        }
        return new String[]{ext, data};
    }

    /** Allow only A-Z, 0-9, _ and - in file/folder names (prevents path traversal) */
    private String safe(String s) {
        String cleaned = s.replaceAll("[^A-Za-z0-9_-]", "");
        return cleaned.isEmpty() ? "UNKNOWN" : cleaned;
    }
}
