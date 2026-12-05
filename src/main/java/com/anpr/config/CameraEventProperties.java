package com.anpr.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Settings for receiving camera pushes DIRECTLY in Java
 * (this replaces the old Python ANPR_Server.exe and its .env file).
 *
 * application.yml / C:/anpr_config/anpr-plant.yml:
 *
 *   anpr:
 *     camera-events:
 *       enabled: true
 *       json-folder:  C:/anpr_camera_events/event_json     # raw camera JSON per camera IP
 *       image-folder: C:/anpr_camera_events/event_images   # raw camera image per camera IP
 *       default-camera-ip: 10.236.253.46                    # used only when the push comes from localhost
 *       plate-cooldown-seconds: 60                          # same plate, same camera → ignored for 60s
 *       noplate-cooldown-seconds: 20                        # unreadable plate → ignored for 20s
 *       freshness-seconds: 15                               # /get_vehicle returns events younger than this
 *
 * Old Python .env  →  new property
 *   SAVE_FOLDER               → anpr.camera-events.json-folder
 *   IMAGE_FOLDER              → anpr.camera-events.image-folder
 *   CAMERA_IP                 → anpr.camera-events.default-camera-ip
 *   PLATE_COOLDOWN_SECONDS    → anpr.camera-events.plate-cooldown-seconds
 *   NOPLATE_COOLDOWN_SECONDS  → anpr.camera-events.noplate-cooldown-seconds
 *   JAVA_API_URL              → not needed any more (records are saved directly, no HTTP hop)
 *   SERVER_PORT               → server.port (the camera must push to this Java port now)
 */
@Component
@ConfigurationProperties(prefix = "anpr.camera-events")
public class CameraEventProperties {

    /** false = camera pushes are only acknowledged (and still go to the WebSocket / validation path) */
    private boolean enabled = true;

    /** Raw camera JSON is saved here, in a sub-folder per camera IP */
    private String jsonFolder = "C:/anpr_camera_events/event_json";

    /** Raw camera image is saved here, in a sub-folder per camera IP */
    private String imageFolder = "C:/anpr_camera_events/event_images";

    /** Fallback camera IP — only used when the push arrives from localhost / no IP is known */
    private String defaultCameraIp = "";

    /** Same plate from the same camera within this many seconds is treated as a duplicate */
    private int plateCooldownSeconds = 60;

    /** Unreadable-plate snapshots from the same camera within this many seconds are ignored */
    private int noplateCooldownSeconds = 20;

    /** /get_vehicle only returns an event that arrived within this many seconds */
    private int freshnessSeconds = 15;

    /** Save the raw camera JSON to json-folder */
    private boolean saveRawJson = true;

    /** Save the decoded camera image to image-folder (the vehicle record keeps its own copy too) */
    private boolean saveEventImage = true;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getJsonFolder() { return jsonFolder; }
    public void setJsonFolder(String jsonFolder) { this.jsonFolder = jsonFolder; }

    public String getImageFolder() { return imageFolder; }
    public void setImageFolder(String imageFolder) { this.imageFolder = imageFolder; }

    public String getDefaultCameraIp() { return defaultCameraIp; }
    public void setDefaultCameraIp(String defaultCameraIp) { this.defaultCameraIp = defaultCameraIp; }

    public int getPlateCooldownSeconds() { return plateCooldownSeconds; }
    public void setPlateCooldownSeconds(int plateCooldownSeconds) { this.plateCooldownSeconds = plateCooldownSeconds; }

    public int getNoplateCooldownSeconds() { return noplateCooldownSeconds; }
    public void setNoplateCooldownSeconds(int noplateCooldownSeconds) { this.noplateCooldownSeconds = noplateCooldownSeconds; }

    public int getFreshnessSeconds() { return freshnessSeconds; }
    public void setFreshnessSeconds(int freshnessSeconds) { this.freshnessSeconds = freshnessSeconds; }

    public boolean isSaveRawJson() { return saveRawJson; }
    public void setSaveRawJson(boolean saveRawJson) { this.saveRawJson = saveRawJson; }

    public boolean isSaveEventImage() { return saveEventImage; }
    public void setSaveEventImage(boolean saveEventImage) { this.saveEventImage = saveEventImage; }
}
