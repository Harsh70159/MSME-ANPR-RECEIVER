package com.anpr.service;

import com.anpr.model.PlateInfo;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Latest camera event per camera IP, kept in memory — used by POST /get_vehicle.
 * Java port of the Python service's storage.py (save_event / get_event / mark_consumed).
 *
 * The newest event is also stored under the "default" key, so a /get_vehicle call with
 * an unknown (or no) camera IP returns the newest event from any camera — same as Python.
 */
@Component
public class CameraEventStore {

    public static final String DEFAULT_KEY = "default";

    private final Map<String, LatestEvent> latestEvents = new HashMap<>();

    public synchronized void save(String cameraIp, PlateInfo plateInfo, String detectedTime, String jsonFile) {
        LatestEvent event = new LatestEvent(cameraIp, plateInfo, detectedTime, System.currentTimeMillis(), jsonFile);
        latestEvents.put(cameraIp, event);
        latestEvents.put(DEFAULT_KEY, event);
    }

    /** Event for this camera; falls back to the newest event of any camera. null if none. */
    public synchronized LatestEvent get(String cameraIp) {
        if (cameraIp != null && !cameraIp.isEmpty() && latestEvents.containsKey(cameraIp)) {
            return latestEvents.get(cameraIp).copy();
        }
        LatestEvent def = latestEvents.get(DEFAULT_KEY);
        return def != null ? def.copy() : null;
    }

    /** Marks the event as used, so the same vehicle is not returned twice. */
    public synchronized void markConsumed(String cameraIp) {
        if (cameraIp != null && !cameraIp.isEmpty() && latestEvents.containsKey(cameraIp)) {
            latestEvents.get(cameraIp).consumed = true;
        } else if (latestEvents.get(DEFAULT_KEY) != null) {
            latestEvents.get(DEFAULT_KEY).consumed = true;
        }
    }

    /** Snapshot of all camera events (without the "default" alias) — for the status endpoint */
    public synchronized List<LatestEvent> all() {
        List<LatestEvent> list = new ArrayList<>();
        for (Map.Entry<String, LatestEvent> e : latestEvents.entrySet()) {
            if (!DEFAULT_KEY.equals(e.getKey())) list.add(e.getValue().copy());
        }
        return list;
    }

    public static class LatestEvent {
        private final String cameraIp;
        private final PlateInfo plateInfo;
        private final String detectedTime;   // camera SnapTime (or server time)
        private final long receivedAtMillis; // server receive time
        private final String jsonFile;
        private boolean consumed;

        LatestEvent(String cameraIp, PlateInfo plateInfo, String detectedTime, long receivedAtMillis, String jsonFile) {
            this.cameraIp = cameraIp;
            this.plateInfo = plateInfo;
            this.detectedTime = detectedTime;
            this.receivedAtMillis = receivedAtMillis;
            this.jsonFile = jsonFile;
        }

        LatestEvent copy() {
            LatestEvent c = new LatestEvent(cameraIp, plateInfo, detectedTime, receivedAtMillis, jsonFile);
            c.consumed = consumed;
            return c;
        }

        public String getCameraIp() { return cameraIp; }
        public PlateInfo getPlateInfo() { return plateInfo; }
        public String getDetectedTime() { return detectedTime; }
        public long getReceivedAtMillis() { return receivedAtMillis; }
        public String getJsonFile() { return jsonFile; }
        public boolean isConsumed() { return consumed; }

        public double ageSeconds() {
            return (System.currentTimeMillis() - receivedAtMillis) / 1000.0;
        }
    }
}
