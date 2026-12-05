package com.anpr.config;

import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Plant / camera mapping — loaded from an EXTERNAL file on the server:
 *   C:/anpr_config/anpr-plant.yml        (default)
 *   or the path in the ANPR_PLANT_CONFIG environment variable
 *
 *   anpr:
 *     plant:
 *       default-code: UCC
 *       default-stage: YARD_IN
 *       cameras:
 *         "[192.168.1.54]":
 *           plant-code: UCC
 *           stage: YARD_IN
 *
 * Edit the file → restart the service. No rebuild needed.
 * NOTE: IP addresses contain dots, so the key must be wrapped in "[...]".
 */
@Data
@Component
@ConfigurationProperties(prefix = "anpr.plant")
public class PlantProperties {

    private static final Logger logger = LoggerFactory.getLogger(PlantProperties.class);

    /** Must match the default in application.yml (spring.config.import) */
    public static final String DEFAULT_CONFIG_FILE = "C:/anpr_config/anpr-plant.yml";

    /** This server's plant — used when no camera mapping matches */
    private String defaultCode;

    /** Used when the camera mapping has no stage */
    private String defaultStage;

    /** cameraIp → (plantCode, stage) */
    private Map<String, CameraMapping> cameras = new LinkedHashMap<>();

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @Autowired
    private Environment environment;

    @Data
    public static class CameraMapping {
        private String plantCode;
        private String stage;
    }

    @PostConstruct
    void logLoaded() {
        String file = environment.getProperty("ANPR_PLANT_CONFIG", DEFAULT_CONFIG_FILE);
        boolean found = Files.isRegularFile(Paths.get(file));
        if (found) {
            logger.info("PLANT CONFIG — file: {} (found)", file);
        } else {
            logger.warn("PLANT CONFIG — file: {} (NOT FOUND — create it, or set ANPR_PLANT_CONFIG)", file);
        }

        logger.info("PLANT CONFIG — default-code: {} | default-stage: {} | cameras mapped: {}",
                defaultCode, defaultStage, cameras.size());
        cameras.forEach((ip, m) ->
                logger.info("PLANT CONFIG -   camera {} -> plant {} | stage {}", ip, m.getPlantCode(), m.getStage()));
        if ((defaultCode == null || defaultCode.trim().isEmpty()) && cameras.isEmpty()) {
            logger.warn("PLANT CONFIG — no plant code configured! Check {} " +
                    "(otherwise every request must include plantCode)", file);
        }
    }
}
