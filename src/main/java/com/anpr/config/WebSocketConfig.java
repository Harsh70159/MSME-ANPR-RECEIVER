package com.anpr.config;

import com.anpr.websocket.AnprWebSocketHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final AnprWebSocketHandler anprWebSocketHandler;

    public WebSocketConfig(AnprWebSocketHandler anprWebSocketHandler) {
        this.anprWebSocketHandler = anprWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Maps to: @app.websocket("/ws/anpr")
        registry.addHandler(anprWebSocketHandler, "/ws/anpr")
                .setAllowedOrigins("*");
    }
}
