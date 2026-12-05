package com.anpr.service;

import com.anpr.model.PlateInfo;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Reads plate, confidence, time, image and camera IP from a raw CP Plus camera push.
 *
 * Java port of the Python service's (camera_events.py):
 *   extract_plate_info()     → {@link #extractPlateInfo(JsonNode)}
 *   extract_picture_base64() → {@link #extractPictureBase64(JsonNode)}
 *   get_camera_ip()          → {@link #resolveCameraIp(String, String, String, JsonNode, String)}
 *
 * The lookup order of every field is the same as the Python code, so the same camera
 * payload gives the same result as before.
 */
@Component
public class CameraPayloadParser {

    private static final DateTimeFormatter PICTURE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** Plate texts the camera sends when it could not read the plate */
    private static final Set<String> INVALID_PLATES =
            new HashSet<>(Arrays.asList("UNKNOWN", "NOPLATE", "NULL", "NONE", "0"));

    private static final java.util.regex.Pattern IPV4 =
            java.util.regex.Pattern.compile("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$");

    private static final Set<String> LOCAL_HOSTS =
            new HashSet<>(Arrays.asList("127.0.0.1", "localhost", "::1", "0:0:0:0:0:0:0:1"));

    // ═══════════════════════════════════════════════════════════════════
    //  Plate / confidence / time
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Plate   → Picture.Plate.{PlateNumber | PlateText | LicensePlate}  or  root.PlateNumber
     * Conf    → Picture.Plate.Confidence   (81 → 0.81, rounded to 2 decimals, bad value → 0.0)
     * Time    → Picture.SnapInfo.{SnapTime | AccurateTime}  ("2026-04-15 17:39:28.123" → "2026-04-15T17:39:28")
     */
    public PlateInfo extractPlateInfo(JsonNode data) {
        JsonNode pic = obj(data, "Picture");

        JsonNode plateObj = firstTruthy(obj(pic, "Plate"), obj(data, "Plate"));

        String rawPlate = firstText(
                text(plateObj, "PlateNumber"),
                text(plateObj, "PlateText"),
                text(plateObj, "LicensePlate"),
                text(data, "PlateNumber"));

        String cleanPlate = null;
        if (rawPlate != null && !rawPlate.trim().isEmpty()) {
            String sanitized = rawPlate.trim().replaceAll("[^A-Za-z0-9]", "").toUpperCase();
            if (!INVALID_PLATES.contains(sanitized) && sanitized.length() >= 4) {
                cleanPlate = sanitized;
            }
        }

        double confScore;
        try {
            JsonNode rawConf = plateObj != null ? plateObj.get("Confidence") : null;
            double confVal;
            if (rawConf == null || rawConf.isNull()) {
                confVal = 0.0;
            } else if (rawConf.isNumber()) {
                confVal = rawConf.asDouble();
            } else {
                confVal = Double.parseDouble(rawConf.asText().trim()); // throws on bad text
            }
            if (confVal > 1.0) confVal = confVal / 100.0;
            confScore = Math.round(confVal * 100.0) / 100.0;
        } catch (NumberFormatException e) {
            confScore = 0.0;
        }

        JsonNode snapInfo = firstTruthy(obj(pic, "SnapInfo"), obj(data, "SnapInfo"));
        String snapTime = firstText(text(snapInfo, "SnapTime"), text(snapInfo, "AccurateTime"));

        String pictureTime;
        if (snapTime != null && !snapTime.isEmpty()) {
            pictureTime = snapTime.split("\\.")[0].replace(' ', 'T');
        } else {
            pictureTime = LocalDateTime.now().format(PICTURE_TIME_FMT);
        }

        return new PlateInfo(cleanPlate, confScore, pictureTime);
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Image
    // ═══════════════════════════════════════════════════════════════════

    /**
     * First image found, in this order (same as Python):
     *   Picture.PlatePic   .PicData / .Content
     *   Picture.VehiclePic .Content / .PicData
     *   Picture.CombinPic[0].Content / .PicData
     *   Picture.NormalPic  .PicData / .Content
     *   root.PicData / root.Content
     *
     * @return the base64 text exactly as the camera sent it, or null
     */
    public String extractPictureBase64(JsonNode data) {
        JsonNode pic = obj(data, "Picture");

        JsonNode platePic = objOnly(pic, "PlatePic");
        String v = firstText(text(platePic, "PicData"), text(platePic, "Content"));
        if (v != null) return v;

        JsonNode vehPic = objOnly(pic, "VehiclePic");
        v = firstText(text(vehPic, "Content"), text(vehPic, "PicData"));
        if (v != null) return v;

        JsonNode comb = pic != null ? pic.get("CombinPic") : null;
        if (comb != null && comb.isArray() && comb.size() > 0 && comb.get(0).isObject()) {
            v = firstText(text(comb.get(0), "Content"), text(comb.get(0), "PicData"));
            if (v != null) return v;
        }

        JsonNode normPic = objOnly(pic, "NormalPic");
        v = firstText(text(normPic, "PicData"), text(normPic, "Content"));
        if (v != null) return v;

        return firstText(text(data, "PicData"), text(data, "Content"));
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Camera IP
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Which camera sent the push. Order (same as Python):
     *   1. X-Camera-IP header
     *   2. "camera_ip" / "cameraIp" in the JSON body
     *   2b. Picture.SnapInfo.DeviceID when it is an IP (camera's ITSAPI "Device ID" = camera IP — cloud setup)
     *   3. first IP in X-Forwarded-For
     *   4. the TCP sender (camera) address — unless it is localhost
     *   5. anpr.camera-events.default-camera-ip
     *   6. the sender address / "unknown_camera"
     */
    public String resolveCameraIp(String headerCameraIp, String headerForwardedFor, String remoteAddr,
                                  JsonNode data, String defaultCameraIp) {
        if (headerCameraIp != null && !headerCameraIp.trim().isEmpty()) {
            return headerCameraIp.trim();
        }
        if (data != null && data.isObject()) {
            String fromBody = firstText(text(data, "camera_ip"), text(data, "cameraIp"));
            if (fromBody != null) return fromBody.trim();

            // Cloud receiver: the camera's own IP is hidden behind the plant's public IP.
            // Put the camera IP in the camera's ITSAPI "Device ID" field — it arrives as
            // Picture.SnapInfo.DeviceID. Only used when it looks like an IP (a normal UUID is ignored).
            String deviceId = firstText(text(obj(obj(data, "Picture"), "SnapInfo"), "DeviceID"),
                    text(obj(data, "SnapInfo"), "DeviceID"), text(data, "DeviceID"));
            if (deviceId != null && IPV4.matcher(deviceId.trim()).matches()) {
                return deviceId.trim();
            }
        }
        if (headerForwardedFor != null && !headerForwardedFor.trim().isEmpty()) {
            String first = headerForwardedFor.split(",")[0].trim();
            // Azure adds the client port ("103.21.4.9:51234") — keep only an IPv4 address
            if (first.indexOf(':') == first.lastIndexOf(':') && first.contains(":")) {
                first = first.substring(0, first.indexOf(':'));
            }
            return first;
        }
        if (remoteAddr != null && !remoteAddr.isEmpty() && !LOCAL_HOSTS.contains(remoteAddr)) {
            return remoteAddr;
        }
        if (defaultCameraIp != null && !defaultCameraIp.trim().isEmpty()) {
            return defaultCameraIp.trim();
        }
        return (remoteAddr != null && !remoteAddr.isEmpty()) ? remoteAddr : "unknown_camera";
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Helpers — mimic Python's dict.get() + "or" truthiness
    // ═══════════════════════════════════════════════════════════════════

    /** child object/value if present and "truthy" (non-null, non-empty), else null */
    private static JsonNode obj(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) return null;
        JsonNode n = parent.get(field);
        return truthy(n) ? n : null;
    }

    /** child only if it is a JSON object (Python: isinstance(x, dict)) */
    private static JsonNode objOnly(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) return null;
        JsonNode n = parent.get(field);
        return (n != null && n.isObject()) ? n : null;
    }

    /** text of a truthy scalar field, else null */
    private static String text(JsonNode parent, String field) {
        if (parent == null || !parent.isObject()) return null;
        JsonNode n = parent.get(field);
        if (!truthy(n) || n.isContainerNode()) return null;
        String s = n.asText();
        return s.isEmpty() ? null : s;
    }

    private static boolean truthy(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) return false;
        if (n.isContainerNode()) return n.size() > 0;
        if (n.isTextual()) return !n.asText().isEmpty();
        if (n.isBoolean()) return n.asBoolean();
        if (n.isNumber()) return n.asDouble() != 0.0;
        return true;
    }

    private static JsonNode firstTruthy(JsonNode... nodes) {
        for (JsonNode n : nodes) if (truthy(n)) return n;
        return null;
    }

    private static String firstText(String... values) {
        for (String v : values) if (v != null && !v.isEmpty()) return v;
        return null;
    }
}
