package com.anpr.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;


@Service
public class ImageSaveService {

    private static final Logger logger = LoggerFactory.getLogger(ImageSaveService.class);

    @Value("${anpr.image.save.path:C:/anpr_images/}")
    private String imageSavePath;


    public String saveImage(String base64Image, String vehicleNumber, String imageType) {
        if (base64Image == null || base64Image.trim().isEmpty()) {
            logger.warn("STEP 3 — No image to save for vehicle: {}", vehicleNumber);
            return null;
        }

        try {
            //  Create the directory if it does not exist
            Files.createDirectories(Paths.get(imageSavePath));

            //  Strip the data-url prefix if present
            String cleanBase64 = base64Image;
            if (cleanBase64.contains(",")) {
                cleanBase64 = cleanBase64.split(",")[1];
            }

            //  File name: VehicleNo_ImageType_Timestamp.jpg
            String timestamp = LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String fileName = vehicleNumber + "_" + imageType + "_" + timestamp + ".jpg";
            String fullPath = imageSavePath + File.separator + fileName;

            //  Decode and save
            byte[] imageBytes = Base64.getDecoder().decode(cleanBase64);
            try (FileOutputStream fos = new FileOutputStream(fullPath)) {
                fos.write(imageBytes);
            }

            logger.info("STEP 3 — Image saved: {}", fullPath);
            return fullPath;

        } catch (IllegalArgumentException e) {
            logger.error("STEP 3 — Invalid Base64 for vehicle: {} — {}", vehicleNumber, e.getMessage());
            return null;
        } catch (Exception e) {
            logger.error("STEP 3 — Image save failed for vehicle: {} — {}", vehicleNumber, e.getMessage());
            return null;
        }
    }
}
