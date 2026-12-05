package com.anpr.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * RestTemplate used to push data to central, exposed as a Spring bean
 * (CentralSyncService autowires it — this makes it easy to replace with a
 * @MockBean in tests, which is why it's defined here instead of being built
 * manually inside the service).
 */
@Configuration
public class RestTemplateConfig {

	/*
	 * @Bean public RestTemplate restTemplate( RestTemplateBuilder builder,
	 * 
	 * @Value("${anpr.central-sync.connect-timeout-ms:5000}") long connectTimeoutMs,
	 * 
	 * @Value("${anpr.central-sync.read-timeout-ms:15000}") long readTimeoutMs) {
	 * return builder .setConnectTimeout(Duration.ofMillis(connectTimeoutMs))
	 * .setReadTimeout(Duration.ofMillis(readTimeoutMs)) .build(); }
	 */
	
    @Bean
    public RestTemplate restTemplate(
            RestTemplateBuilder builder,
            @Value("${anpr.central-sync.connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${anpr.central-sync.read-timeout-ms:15000}") long readTimeoutMs,
            @Value("${anpr.central-sync.username:}") String username,
            @Value("${anpr.central-sync.password:}") String password) {

        RestTemplateBuilder b = builder
                .setConnectTimeout(Duration.ofMillis(connectTimeoutMs))
                .setReadTimeout(Duration.ofMillis(readTimeoutMs));

        // Basic auth for the central service (only if a username is configured)
        if (!username.isEmpty()) {
            b = b.basicAuthentication(username, password);
        }
        return b.build();
    }
}

