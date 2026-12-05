package com.anpr.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Forwarding of camera detections to the SVG service (eplms-svg-service).
 *
 * The receiver only sends the camera's dynamic data:
 *   POST {base-url}{endpoint}   (default /api/anpr/vehicle-event, basic auth)
 *   { "vehicleNumber": "...", "imageBase64": "...", "ipAddress": "<camera IP>", "confidenceScore": 0.87, "pictureTime": "..." }
 *
 * SVG looks the camera IP up in deviceMaster (plant, location, stage) and runs the
 * existing stage flow (Yard-In → trip creation). No camera mapping is needed here.
 * Defaults are in application.yml inside the jar — nothing has to be configured.
 */
@Component
@ConfigurationProperties(prefix = "anpr.svg")
public class SvgProperties {

    /** false = detections are only saved locally, nothing is sent to SVG */
    private boolean enabled = false;

    /** SVG base URL, e.g. https://amzmsmed07.azurewebsites.net or http://192.168.1.10:80 */
    private String baseUrl = "";

    /** SVG basic-auth user (SecurityConfig in the SVG project) */
    private String username = "";

    /** SVG basic-auth password */
    private String password = "";

    /** SVG ANPR API */
    private String defaultEndpoint = "/api/anpr/vehicle-event";

    /** Send the camera image as imageBase64 */
    private boolean sendImage = true;

    /** Detections below this confidence (0–1) are not sent to SVG */
    private double minConfidence = 0.0;

    /** After SVG answered SUCCESS for a plate from a camera, do not send the same plate from that camera again for this long */
    private int successCooldownMinutes = 30;

    /** Retries when SVG is unreachable / returns 5xx (business FAILED answers are never retried) */
    private int maxRetries = 3;
    private long retryDelayMs = 2000;

    private int connectTimeoutMs = 5000;
    private int readTimeoutMs = 30000;

    /** Value for CommonResponseTrip.tripCreationType */
    private String tripCreationType = "ANPR";

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getDefaultEndpoint() { return defaultEndpoint; }
    public void setDefaultEndpoint(String defaultEndpoint) { this.defaultEndpoint = defaultEndpoint; }

    public boolean isSendImage() { return sendImage; }
    public void setSendImage(boolean sendImage) { this.sendImage = sendImage; }

    public double getMinConfidence() { return minConfidence; }
    public void setMinConfidence(double minConfidence) { this.minConfidence = minConfidence; }

    public int getSuccessCooldownMinutes() { return successCooldownMinutes; }
    public void setSuccessCooldownMinutes(int successCooldownMinutes) { this.successCooldownMinutes = successCooldownMinutes; }

    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }

    public long getRetryDelayMs() { return retryDelayMs; }
    public void setRetryDelayMs(long retryDelayMs) { this.retryDelayMs = retryDelayMs; }

    public int getConnectTimeoutMs() { return connectTimeoutMs; }
    public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }

    public int getReadTimeoutMs() { return readTimeoutMs; }
    public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }

    public String getTripCreationType() { return tripCreationType; }
    public void setTripCreationType(String tripCreationType) { this.tripCreationType = tripCreationType; }
}
