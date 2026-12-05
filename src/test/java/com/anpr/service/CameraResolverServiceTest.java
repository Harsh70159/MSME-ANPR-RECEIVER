package com.anpr.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class CameraResolverServiceTest {

    @Autowired
    private CameraResolverService service;

    @Test
    void resolveCamera_knownDeviceId_returnsCorrectLabel() {
        String label = service.resolveCamera("2fc476c5-b233-dd7b-ae9c-b0", "1");
        assertEquals("Gate Out Cam - 1", label);
    }

    @Test
    void resolveCamera_channel2_returnsCam2Label() {
        String label = service.resolveCamera("2fc476c5-b233-dd7b-ae9c-b0", "2");
        assertEquals("Gate Out Cam - 2", label);
    }

    @Test
    void resolveCamera_unknownDevice_returnsDefault() {
        String label = service.resolveCamera("unknown-device-xyz", "1");
        assertNotNull(label);
        assertFalse(label.isEmpty());
    }

    @Test
    void resolveCamera_nullInputs_doesNotThrow() {
        assertDoesNotThrow(() -> service.resolveCamera(null, null));
    }
}
