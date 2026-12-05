package com.anpr.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class AnprWebSocketHandler extends TextWebSocketHandler {

    private static final Logger logger = LoggerFactory.getLogger(AnprWebSocketHandler.class);

    // Connected React UI clients
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();

    // Latest detection per camera — updated on every TollgateInfo push
    private final Map<String, Object> latestByCamera = new ConcurrentHashMap<>();

    // ✅ Last KeepAlive timestamp — used for the camera alive check
    private final AtomicLong lastKeepAliveTime = new AtomicLong(0);

    // 10 minutes — the camera sends a KeepAlive every 5 minutes
    private static final long KEEPALIVE_TIMEOUT_MS = 10 * 60 * 1000L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        sessions.add(session);
        logger.info("UI WebSocket connected: {}", session.getId());
        Object latest = latestByCamera.get("Gate Out Cam - 1");
        if (latest != null) {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(latest)));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        logger.info("UI WebSocket disconnected: {}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // UI ping — ignored
    }

    /**
     * Broadcast to all connected React UI clients
     */
    public void broadcast(Object event) {
        if (sessions.isEmpty()) return;
        String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (Exception e) {
            logger.error("Broadcast failed", e);
            return;
        }
        Set<WebSocketSession> dead = ConcurrentHashMap.newKeySet();
        for (WebSocketSession session : sessions) {
            try {
                if (session.isOpen()) session.sendMessage(new TextMessage(json));
                else dead.add(session);
            } catch (Exception e) {
                dead.add(session);
            }
        }
        sessions.removeAll(dead);
    }

    /**
     * Save latest detection per camera
     * Called by PlateEventProcessor after TollgateInfo received
     */
    public void updateLatest(String cameraLabel, Object event) {
        latestByCamera.put(cameraLabel, event);
    }

    /**
     * Get latest detection
     * Used by AnprValidationService to poll for fresh detection
     */
    public Object getLatest(String cameraLabel) {
        return latestByCamera.get(cameraLabel);
    }

    /**
     * Clear latest — called before waiting for fresh detection
     */
    public void clearLatest(String cameraLabel) {
        latestByCamera.remove(cameraLabel);
        logger.info("Latest detection cleared for: {}", cameraLabel);
    }

    /**
     * ✅ Record KeepAlive timestamp
     * Called by AnprController when camera sends KeepAlive
     * Camera setting: Heartbeat Interface = /NotificationInfo/KeepAlive
     */
    public void recordKeepAlive() {
        lastKeepAliveTime.set(System.currentTimeMillis());
        logger.debug("Camera KeepAlive recorded");
    }

    /**
     * ✅ Camera alive check
     * Returns true if camera sent KeepAlive within last 10 minutes
     * Used by AnprValidationService STEP 1
     */
    public boolean isCameraAlive() {
        long last = lastKeepAliveTime.get();
        if (last == 0) {
            logger.warn("Camera has NEVER sent KeepAlive to this server");
            return false;
        }
        long elapsed = System.currentTimeMillis() - last;
        boolean alive = elapsed < KEEPALIVE_TIMEOUT_MS;
        logger.info("Camera alive: {} (last KeepAlive {}ms ago)", alive, elapsed);
        return alive;
    }
}
