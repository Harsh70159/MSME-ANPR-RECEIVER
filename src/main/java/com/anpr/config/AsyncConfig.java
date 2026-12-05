package com.anpr.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables @Async processing — equivalent to FastAPI's BackgroundTasks
 */
@Configuration
@EnableAsync
public class AsyncConfig {
}
