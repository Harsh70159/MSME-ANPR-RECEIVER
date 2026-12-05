package com.anpr.service;

import com.anpr.config.PlantProperties;
import com.anpr.model.CameraVehicleRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Fills in plantCode / plantStage when the request does not include them.
 *
 * Priority:
 *   1. Value already in the request (manual POST)
 *   2. cameraIp mapping (anpr.plant.cameras)
 *   3. Server default (anpr.plant.default-code / default-stage)
 */
@Service
public class PlantResolverService {

    private static final Logger logger = LoggerFactory.getLogger(PlantResolverService.class);

    @Autowired
    private PlantProperties props;

    public void fillMissing(CameraVehicleRequest req) {
        String ip = req.getCameraIp() != null ? req.getCameraIp().trim() : "";
        PlantProperties.CameraMapping cam = props.getCameras().get(ip);

        if (isBlank(req.getPlantCode())) {
            String code = firstNonBlank(cam != null ? cam.getPlantCode() : null, props.getDefaultCode());
            req.setPlantCode(code);
            logger.info("plantCode resolved for cameraIp [{}] → {}", ip, code);
        }

        if (isBlank(req.getPlantStage())) {
            String stage = firstNonBlank(cam != null ? cam.getStage() : null, props.getDefaultStage());
            req.setPlantStage(stage);
            logger.info("plantStage resolved for cameraIp [{}] → {}", ip, stage);
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (!isBlank(a)) return a.trim();
        if (!isBlank(b)) return b.trim();
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
