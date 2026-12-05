package com.anpr.service;

import com.anpr.config.SvgProperties;
import com.anpr.model.CameraVehicleRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Sends a camera detection to the SVG service.
 *
 *   POST {anpr.svg.base-url}/api/anpr/vehicle-event      (HTTP basic auth)
 *   {
 *     "vehicleNumber":   "RJ14AB1234",            ← plate read by the camera
 *     "imageBase64":     "/9j/4AAQ...",           ← camera image (plain base64)
 *     "ipAddress":       "10.236.250.24",         ← camera IP
 *     "confidenceScore": 0.87,
 *     "pictureTime":     "2026-11-21T10:00:01"
 *   }
 *
 * SVG finds the camera in deviceMaster by ipAddress, decides the stage (Yard-In, Gate-In ...)
 * and runs the existing flow. It answers {"status":"SUCCESS"|"FAILED"|"SKIPPED","responseMsg":"..."}.
 *
 * The camera fires every ~2 seconds while a truck stands in front of it:
 *   - CameraEventService already drops the same plate for 60s (plate-cooldown-seconds)
 *   - SVG is called once per detection; only "connection refused / host not found" is retried
 *     (a 500 or timeout is NOT re-sent, because the trip may already have been created)
 *   - after SVG said SUCCESS, the same plate from the same camera is not sent again for
 *     success-cooldown-minutes (30). FAILED answers (docs invalid etc.) can be retried on the
 *     next detection after the 60s plate cooldown.
 */
@Service
public class SvgTripService {

    private static final Logger logger = LoggerFactory.getLogger(SvgTripService.class);
    private static final int MAX_RESULTS = 50;

    private final SvgProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    /** plate|url → time of last SUCCESS */
    private final Map<String, Long> lastSuccess = new HashMap<>();
    /** newest first */
    private final LinkedList<SvgCallResult> recent = new LinkedList<>();

    public SvgTripService(SvgProperties props) {
        this.props = props;
    }

    /** Called for every accepted camera detection (background thread). */
    public SvgCallResult forwardDetection(CameraVehicleRequest req, String rawImageBase64) {
        return forward(req, rawImageBase64, null, false);
    }

    /**
     * Only vehicleNumber, cameraIp, confidenceScore and pictureTime of req are used.
     * @param endpointOverride null = anpr.svg.default-endpoint
     * @param ignoreCooldown   true for manual tests
     */
    public SvgCallResult forward(CameraVehicleRequest req, String rawImageBase64,
                                 String endpointOverride, boolean ignoreCooldown) {
        String cameraIp = req.getCameraIp() != null ? req.getCameraIp().trim() : null;
        String endpoint = firstNonBlank(endpointOverride, props.getDefaultEndpoint());

        SvgCallResult r = new SvgCallResult();
        r.time = LocalDateTime.now().toString();
        r.vehicleNumber = req.getVehicleNumber();
        r.cameraIp = cameraIp;
        r.confidenceScore = req.getConfidenceScore();

        if (!props.isEnabled()) {
            return skipped(r, "SVG forwarding disabled (anpr.svg.enabled=false)", false);
        }
        if (isBlank(props.getBaseUrl())) {
            return skipped(r, "anpr.svg.base-url is not set", true);
        }
        if (endpoint == null) {
            return skipped(r, "anpr.svg.default-endpoint is not set", true);
        }
        String url = props.getBaseUrl().trim().replaceAll("/+$", "") + "/" + endpoint.trim().replaceAll("^/+", "");
        r.url = url;

        if (req.getConfidenceScore() != null && req.getConfidenceScore() < props.getMinConfidence()) {
            return skipped(r, "confidence " + req.getConfidenceScore() + " < min-confidence " + props.getMinConfidence(), true);
        }

        String cooldownKey = req.getVehicleNumber() + "|" + cameraIp;
        if (!ignoreCooldown) {
            synchronized (lastSuccess) {
                Long last = lastSuccess.get(cooldownKey);
                long cooldownMs = props.getSuccessCooldownMinutes() * 60_000L;
                if (last != null && System.currentTimeMillis() - last < cooldownMs) {
                    return skipped(r, "already SUCCESS from this camera " + ((System.currentTimeMillis() - last) / 1000)
                            + "s ago (success-cooldown-minutes=" + props.getSuccessCooldownMinutes() + ")", true);
                }
            }
        }

        // ── payload: camera dynamic data only ─────────────────────────────
        boolean withImage = props.isSendImage() && !isBlank(rawImageBase64);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("vehicleNumber", req.getVehicleNumber());
        payload.put("imageBase64", withImage ? rawImageBase64 : null);
        payload.put("ipAddress", cameraIp);
        payload.put("confidenceScore", req.getConfidenceScore());
        payload.put("pictureTime", req.getPictureTime());
        r.imageSent = withImage;

        byte[] body;
        try {
            body = mapper.writeValueAsBytes(payload);
        } catch (Exception e) {
            r.status = "ERROR";
            r.responseMsg = "payload build failed: " + e.getMessage();
            return remember(r);
        }

        logger.info("[SVG] -> POST {} | vehicle={} cameraIp={} conf={} image={} ({} bytes)",
                url, req.getVehicleNumber(), cameraIp, req.getConfidenceScore(),
                withImage ? "yes" : "no", body.length);

        long start = System.currentTimeMillis();
        int attempts = Math.max(1, props.getMaxRetries());
        for (int attempt = 1; attempt <= attempts; attempt++) {
            r.attempts = attempt;
            try {
                HttpResult http = post(url, body);
                r.httpStatus = http.status;
                r.rawResponse = http.body.length() > 1000 ? http.body.substring(0, 1000) + "..." : http.body;
                parseSvgResponse(r, http);
                // Never re-send after SVG answered (also not on 500): the stage flow may already have
                // created the trip before it failed — a retry could create a duplicate trip.
                break;
            } catch (java.net.ConnectException | java.net.UnknownHostException | java.net.NoRouteToHostException e) {
                // request never reached SVG → safe to retry
                r.status = "ERROR";
                r.responseMsg = "SVG not reachable: " + e.getClass().getSimpleName() + ": " + e.getMessage();
                if (attempt < attempts) {
                    logger.warn("[SVG] {} (attempt {}/{}) - retrying in {}ms", r.responseMsg, attempt, attempts, props.getRetryDelayMs());
                    sleep(props.getRetryDelayMs());
                }
            } catch (java.net.SocketTimeoutException e) {
                r.status = "ERROR";
                r.responseMsg = "SVG did not answer within " + (props.getReadTimeoutMs() / 1000)
                        + "s - the stage may still have completed, check the trip before sending again";
                break;
            } catch (IOException e) {
                r.status = "ERROR";
                r.responseMsg = "SVG call failed: " + e.getClass().getSimpleName() + ": " + e.getMessage();
                break;
            }
        }
        r.durationMs = System.currentTimeMillis() - start;

        if ("SUCCESS".equalsIgnoreCase(r.status)) {
            synchronized (lastSuccess) {
                lastSuccess.put(cooldownKey, System.currentTimeMillis());
                if (lastSuccess.size() > 2000) lastSuccess.clear();
            }
            logger.info("[SVG] <- SUCCESS vehicle={} : {} ({}ms)", r.vehicleNumber, r.responseMsg, r.durationMs);
        } else {
            logger.warn("[SVG] <- {} vehicle={} http={} : {} ({}ms)", r.status, r.vehicleNumber, r.httpStatus, r.responseMsg, r.durationMs);
        }
        return remember(r);
    }

    private void parseSvgResponse(SvgCallResult r, HttpResult http) {
        if (http.status == 401 || http.status == 403) {
            r.status = "ERROR";
            r.responseMsg = "SVG rejected the login (HTTP " + http.status + ") - check anpr.svg.username / anpr.svg.password";
            return;
        }
        if (http.status == 404) {
            r.status = "ERROR";
            r.responseMsg = "SVG API not found (HTTP 404) at " + r.url
                    + " - this SVG server does not have the new ANPR code. Deploy the updated SVG there,"
                    + " or point anpr.svg.base-url to the SVG that has it (e.g. http://localhost:8081)";
            return;
        }
        if (http.status >= 500) {
            r.status = "ERROR";
            r.responseMsg = "SVG internal error (HTTP " + http.status + ") - see the SVG console log for the stack trace. "
                    + "Not re-sent automatically (the trip may already be created). Body: "
                    + (http.body.length() > 300 ? http.body.substring(0, 300) : http.body);
            return;
        }
        if (http.status >= 400) {
            r.status = "ERROR";
            r.responseMsg = "SVG HTTP " + http.status + ": "
                    + (http.body.length() > 300 ? http.body.substring(0, 300) : http.body);
            return;
        }
        try {
            JsonNode n = mapper.readTree(http.body);
            if (n != null && n.isObject()) {
                r.status = n.path("status").asText(http.status < 300 ? "UNKNOWN" : "ERROR");
                if (n.hasNonNull("stage")) r.stage = n.path("stage").asText();
                if (n.hasNonNull("stageLocation")) r.stageLocation = n.path("stageLocation").asText();
                if (n.hasNonNull("plantCode")) r.plantCode = n.path("plantCode").asText();
                if (n.hasNonNull("deviceName")) r.deviceName = n.path("deviceName").asText();
                r.responseMsg = n.has("responseMsg") ? n.path("responseMsg").asText()
                        : n.has("message") ? n.path("message").asText() : http.body;
                return;
            }
        } catch (Exception ignored) {
            // not JSON
        }
        r.status = http.status < 300 ? "UNKNOWN" : "ERROR";
        r.responseMsg = "HTTP " + http.status + ": " + (http.body.length() > 300 ? http.body.substring(0, 300) : http.body);
    }

    private HttpResult post(String url, byte[] body) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setRequestMethod("POST");
            con.setConnectTimeout(props.getConnectTimeoutMs());
            con.setReadTimeout(props.getReadTimeoutMs());
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            con.setRequestProperty("Accept", "application/json");
            if (!isBlank(props.getUsername())) {
                String token = Base64.getEncoder().encodeToString(
                        (props.getUsername() + ":" + (props.getPassword() == null ? "" : props.getPassword()))
                                .getBytes(StandardCharsets.UTF_8));
                con.setRequestProperty("Authorization", "Basic " + token);
            }
            con.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = con.getOutputStream()) {
                os.write(body);
            }
            int status = con.getResponseCode();
            InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
            return new HttpResult(status, readAll(in));
        } finally {
            con.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private SvgCallResult skipped(SvgCallResult r, String reason, boolean remember) {
        r.status = "SKIPPED";
        r.responseMsg = reason;
        logger.info("[SVG] skipped vehicle={} camera={} : {}", r.vehicleNumber, r.cameraIp, reason);
        return remember ? remember(r) : r;
    }

    private SvgCallResult remember(SvgCallResult r) {
        synchronized (recent) {
            recent.addFirst(r);
            while (recent.size() > MAX_RESULTS) recent.removeLast();
        }
        return r;
    }

    /** Last SVG calls, newest first — GET /api/anpr/svg/results */
    public List<SvgCallResult> recentResults() {
        synchronized (recent) {
            return new ArrayList<>(recent);
        }
    }

    public Map<String, Object> settings() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", props.isEnabled());
        m.put("baseUrl", props.getBaseUrl());
        m.put("defaultEndpoint", props.getDefaultEndpoint());
        m.put("username", props.getUsername());
        m.put("passwordSet", !isBlank(props.getPassword()));
        m.put("sendImage", props.isSendImage());
        m.put("minConfidence", props.getMinConfidence());
        m.put("successCooldownMinutes", props.getSuccessCooldownMinutes());
        return m;
    }

    /** Forget the SUCCESS cooldown of one plate from one camera (Postman "force": true) */
    public void forgetSuccess(String plate, String cameraIp) {
        synchronized (lastSuccess) {
            lastSuccess.remove(plate + "|" + cameraIp);
        }
    }

    /** Forget SUCCESS cooldowns (testing) */
    public void resetCooldown() {
        synchronized (lastSuccess) {
            lastSuccess.clear();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (!isBlank(v)) return v.trim();
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static class HttpResult {
        final int status;
        final String body;

        HttpResult(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** One SVG call — shown in /api/anpr/svg/results and returned by the manual test API */
    public static class SvgCallResult {
        private String time;
        private String vehicleNumber;
        private String cameraIp;
        private String plantCode;      // from SVG answer (deviceMaster)
        private String deviceName;     // from SVG answer (deviceMaster)
        private String stageLocation;  // from SVG answer (deviceMaster.location_name)
        private String stage;          // from SVG answer (YARD_IN ...)
        private Double confidenceScore;
        private String url;
        private boolean imageSent;
        private Integer httpStatus;
        private String status;      // SUCCESS / FAILED / SKIPPED (SVG answer or local skip) / ERROR
        private String responseMsg;
        private String rawResponse;
        private int attempts;
        private long durationMs;

        public String getTime() { return time; }
        public String getVehicleNumber() { return vehicleNumber; }
        public String getCameraIp() { return cameraIp; }
        public String getPlantCode() { return plantCode; }
        public String getDeviceName() { return deviceName; }
        public String getStageLocation() { return stageLocation; }
        public String getStage() { return stage; }
        public Double getConfidenceScore() { return confidenceScore; }
        public String getUrl() { return url; }
        public boolean isImageSent() { return imageSent; }
        public Integer getHttpStatus() { return httpStatus; }
        public String getStatus() { return status; }
        public String getResponseMsg() { return responseMsg; }
        public String getRawResponse() { return rawResponse; }
        public int getAttempts() { return attempts; }
        public long getDurationMs() { return durationMs; }

        @Override
        public String toString() {
            return "SvgCallResult{" + status + " vehicle=" + vehicleNumber + " http=" + httpStatus + " msg=" + responseMsg + "}";
        }
    }
}
