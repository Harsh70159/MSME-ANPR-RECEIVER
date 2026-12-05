package com.anpr;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.anpr.config.PlantProperties;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@SpringBootApplication
@EnableScheduling // STEP 4 — local-to-central batch sync scheduler (CentralSyncService)
public class AnprApplication {

    @Autowired
    private Environment environment;

    public static void main(String[] args) {
        SpringApplication.run(AnprApplication.class, args);
    }

    /** Prints the real server IP(s) and port once the app has fully started. */
    @EventListener(ApplicationReadyEvent.class)
    public void printStartupInfo() {
        String port = environment.getProperty("local.server.port",
                environment.getProperty("server.port", "8099"));
        String configFile = environment.getProperty("ANPR_PLANT_CONFIG", PlantProperties.DEFAULT_CONFIG_FILE);

        StringBuilder sb = new StringBuilder();
        sb.append("\n==============================================================\n");
        sb.append("  ANPR Receiver v2.0 — started on port ").append(port).append("\n");
        sb.append("  Plant config : ").append(configFile).append("\n");
        sb.append("  SVG target   : ").append(environment.getProperty("anpr.svg.base-url", "-"))
          .append(environment.getProperty("anpr.svg.default-endpoint", "/api/anpr/vehicle-event"))
          .append("  (enabled=").append(environment.getProperty("anpr.svg.enabled", "false")).append(")\n");
        sb.append("  Camera Platform Server → IP: <this server>  Port: ").append(port)
          .append("  ANPR Interface: /NotificationInfo/TollgateInfo\n");
        for (String ip : localIpv4Addresses()) {
            sb.append("  ---- ").append(ip).append(" ----\n");
            sb.append("  Camera push     : http://").append(ip).append(':').append(port)
              .append("/NotificationInfo/TollgateInfo\n");
            sb.append("  get_vehicle     : http://").append(ip).append(':').append(port)
              .append("/get_vehicle\n");
            sb.append("  Event status    : http://").append(ip).append(':').append(port)
              .append("/api/anpr/camera-events/status\n");
            sb.append("  React WebSocket : ws://").append(ip).append(':').append(port)
              .append("/ws/anpr\n");
        }
        sb.append("==============================================================\n");
        System.out.println(sb);
    }

    /** All non-loopback IPv4 addresses of this machine (falls back to localhost). */
    private static List<String> localIpv4Addresses() {
        List<String> ips = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) continue;
                for (InetAddress addr : Collections.list(nic.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        ips.add(addr.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
            // fall through to localhost
        }
        if (ips.isEmpty()) ips.add("localhost");
        return ips;
    }
}