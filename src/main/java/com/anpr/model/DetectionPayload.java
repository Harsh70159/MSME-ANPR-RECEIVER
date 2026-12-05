package com.anpr.model;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

// ✅ No DB — plain DTO only
@Data
@Builder
public class DetectionPayload {

    private String plateNumber;
    private Map<String, String> images;
    private String cameraLabel;
    private Integer confidence;
    private String timestamp;
}
