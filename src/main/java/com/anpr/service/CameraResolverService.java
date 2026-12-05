package com.anpr.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Equivalent to Python's GATES_AND_CAMERAS, DEVICE_ID_TO_CAMERA, and resolve_camera()
 */
@Service
public class CameraResolverService {

    @Value("${anpr.default-camera:Gate Out Cam - 1}")
    private String defaultCamera;

    // Equivalent to: DEVICE_ID_TO_CAMERA
    private static final Map<String, String> DEVICE_ID_TO_CAMERA = new HashMap<>();

    static {
        DEVICE_ID_TO_CAMERA.put("2fc476c5-b233-dd7b-ae9c-b0", "Gate Out Cam - 1");
    }

    /**
     * Equivalent to: def resolve_camera(device_id: str, channel_id: str) -> str
     */
    public String resolveCamera(String deviceId, String channelId) {
        if (deviceId == null) deviceId = "";
        if (channelId == null) channelId = "1";

        for (Map.Entry<String, String> entry : DEVICE_ID_TO_CAMERA.entrySet()) {
            if (deviceId.startsWith(entry.getKey())) {
                // Equivalent to: label.replace("- 1", "- 2") if channel_id == "2" else label
                return "2".equals(channelId)
                        ? entry.getValue().replace("- 1", "- 2")
                        : entry.getValue();
            }
        }
        return defaultCamera;
    }

    public String getDefaultCamera() {
        return defaultCamera;
    }
}
